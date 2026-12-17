package com.example.data

import com.example.core.ThemePreferencesStore
import com.example.data.local.LocalConversationEntity
import com.example.data.local.LocalFavoriteEntity
import com.example.data.local.LocalMessageEntity
import com.example.data.local.LocalSearchHistoryEntity
import com.example.data.local.YaFatouLocalDatabase
import com.example.model.AiSpace
import com.example.model.ChatMessage
import com.example.model.Conversation
import com.example.model.FavoriteItem
import com.example.model.SearchHistoryEntry
import com.example.model.UserProfile
import com.google.firebase.Timestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

interface UserDataRepository {
    val isCloudBacked: Boolean

    fun observeUserProfile(): Flow<UserProfile?>
    suspend fun ensureInitialized(): Result<Unit>
    suspend fun updateUserProfile(
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: String,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ): Result<Unit>

    fun observeConversations(): Flow<List<Conversation>>
    fun observeMessages(conversationId: String): Flow<List<ChatMessage>>
    suspend fun createConversation(
        title: String,
        space: AiSpace,
        lastPreview: String,
        webSearchEnabled: Boolean
    ): Result<String>

    suspend fun appendMessage(
        conversationId: String,
        role: String,
        content: String,
        space: AiSpace,
        attachmentLabel: String? = null,
        attachmentMime: String? = null,
        webGrounded: Boolean = false,
        sourcesSummary: String? = null,
        newTitleIfFirst: String? = null
    ): Result<String>

    suspend fun deleteConversation(conversationId: String): Result<Unit>

    fun observeFavorites(): Flow<List<FavoriteItem>>
    suspend fun addFavorite(
        title: String,
        content: String,
        space: AiSpace,
        tags: List<String> = emptyList()
    ): Result<String>

    suspend fun deleteFavorite(favoriteId: String): Result<Unit>

    fun observeSearchHistory(): Flow<List<SearchHistoryEntry>>
    suspend fun addSearchHistory(
        query: String,
        summary: String,
        space: AiSpace
    ): Result<String>

    suspend fun deleteSearchHistory(searchId: String): Result<Unit>
}

class LocalUserDataRepository(
    private val localDb: YaFatouLocalDatabase,
    private val localPrefs: ThemePreferencesStore
) : UserDataRepository {
    override val isCloudBacked: Boolean = false

    override fun observeUserProfile(): Flow<UserProfile?> = localPrefs.localProfileFlow

    override suspend fun ensureInitialized(): Result<Unit> = Result.success(Unit)

    override suspend fun updateUserProfile(
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: String,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ): Result<Unit> = try {
        localPrefs.saveLocalProfile(
            displayName = displayName,
            language = language,
            schoolLevel = schoolLevel,
            themeMode = themeMode,
            webSearchDefault = webSearchDefault,
            autoReadAloud = autoReadAloud,
            reasoningMode = reasoningMode
        )
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override fun observeConversations(): Flow<List<Conversation>> =
        localDb.conversationDao().observeAll().map { rows ->
            rows.map { row ->
                Conversation(
                    id = row.id,
                    userId = "local_guest",
                    title = row.title,
                    space = row.space,
                    lastPreview = row.lastPreview,
                    webSearchEnabled = row.webSearchEnabled,
                    messageCount = row.messageCount,
                    createdAt = Timestamp(row.createdAtMs / 1000L, 0),
                    updatedAt = Timestamp(row.updatedAtMs / 1000L, 0)
                )
            }
        }

    override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
        localDb.messageDao().observeForConversation(conversationId).map { rows ->
            rows.map { row ->
                ChatMessage(
                    id = row.id,
                    userId = "local_guest",
                    role = row.role,
                    content = row.content,
                    space = row.space,
                    attachmentLabel = row.attachmentLabel,
                    attachmentMime = row.attachmentMime,
                    webGrounded = row.webGrounded,
                    sourcesSummary = row.sourcesSummary,
                    createdAt = Timestamp(row.createdAtMs / 1000L, 0)
                )
            }
        }

    override suspend fun createConversation(
        title: String,
        space: AiSpace,
        lastPreview: String,
        webSearchEnabled: Boolean
    ): Result<String> = try {
        val id = "loc_conv_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        localDb.conversationDao().upsert(
            LocalConversationEntity(
                id = id,
                title = title.trim().take(160).ifBlank { "Nouvelle conversation" },
                space = space.name,
                lastPreview = lastPreview.trim().take(500),
                webSearchEnabled = webSearchEnabled,
                messageCount = 0L,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
        Result.success(id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override suspend fun appendMessage(
        conversationId: String,
        role: String,
        content: String,
        space: AiSpace,
        attachmentLabel: String?,
        attachmentMime: String?,
        webGrounded: Boolean,
        sourcesSummary: String?,
        newTitleIfFirst: String?
    ): Result<String> = try {
        val msgId = "loc_msg_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val safeContent = content.trim().take(49_500).ifBlank { "..." }
        localDb.messageDao().insert(
            LocalMessageEntity(
                id = msgId,
                conversationId = conversationId,
                role = if (role == "model") "model" else "user",
                content = safeContent,
                space = space.name,
                attachmentLabel = attachmentLabel,
                attachmentMime = attachmentMime,
                webGrounded = webGrounded,
                sourcesSummary = sourcesSummary,
                createdAtMs = now
            )
        )
        val existing = localDb.conversationDao().getById(conversationId)
        localDb.conversationDao().upsert(
            LocalConversationEntity(
                id = conversationId,
                title = newTitleIfFirst?.trim()?.take(160)?.ifBlank { null }
                    ?: existing?.title ?: "Conversation",
                space = space.name,
                lastPreview = safeContent.replace('\n', ' ').take(480),
                webSearchEnabled = webGrounded,
                messageCount = (existing?.messageCount ?: 0L) + 1L,
                createdAtMs = existing?.createdAtMs ?: now,
                updatedAtMs = now
            )
        )
        Result.success(msgId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override suspend fun deleteConversation(conversationId: String): Result<Unit> = try {
        localDb.messageDao().deleteForConversation(conversationId)
        localDb.conversationDao().deleteById(conversationId)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override fun observeFavorites(): Flow<List<FavoriteItem>> =
        localDb.favoriteDao().observeAll().map { rows ->
            rows.map { row ->
                FavoriteItem(
                    id = row.id,
                    userId = "local_guest",
                    title = row.title,
                    content = row.content,
                    space = row.space,
                    tags = row.tagsCsv.split(',').map { it.trim() }.filter { it.isNotBlank() },
                    createdAt = Timestamp(row.createdAtMs / 1000L, 0)
                )
            }
        }

    override suspend fun addFavorite(
        title: String,
        content: String,
        space: AiSpace,
        tags: List<String>
    ): Result<String> = try {
        val id = "loc_fav_${UUID.randomUUID()}"
        localDb.favoriteDao().upsert(
            LocalFavoriteEntity(
                id = id,
                title = title.trim().take(160).ifBlank { "Réponse enregistrée" },
                content = content.trim().take(49_500).ifBlank { "..." },
                space = space.name,
                tagsCsv = tags.joinToString(","),
                createdAtMs = System.currentTimeMillis()
            )
        )
        Result.success(id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override suspend fun deleteFavorite(favoriteId: String): Result<Unit> = try {
        localDb.favoriteDao().deleteById(favoriteId)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override fun observeSearchHistory(): Flow<List<SearchHistoryEntry>> =
        localDb.searchHistoryDao().observeAll().map { rows ->
            rows.map { row ->
                SearchHistoryEntry(
                    id = row.id,
                    userId = "local_guest",
                    query = row.query,
                    summary = row.summary,
                    space = row.space,
                    createdAt = Timestamp(row.createdAtMs / 1000L, 0)
                )
            }
        }

    override suspend fun addSearchHistory(
        query: String,
        summary: String,
        space: AiSpace
    ): Result<String> = try {
        val id = "loc_search_${UUID.randomUUID()}"
        localDb.searchHistoryDao().upsert(
            LocalSearchHistoryEntity(
                id = id,
                query = query.trim().take(500).ifBlank { "Recherche" },
                summary = summary.trim().take(9500),
                space = space.name,
                createdAtMs = System.currentTimeMillis()
            )
        )
        Result.success(id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override suspend fun deleteSearchHistory(searchId: String): Result<Unit> = try {
        localDb.searchHistoryDao().deleteById(searchId)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }
}

class CloudUserDataRepository(
    private val firestoreRepository: FirestoreRepository,
    private val userId: String,
    private val initialDisplayName: String?,
    private val initialEmail: String?
) : UserDataRepository {
    override val isCloudBacked: Boolean = true

    override fun observeUserProfile(): Flow<UserProfile?> =
        firestoreRepository.observeUserProfile(userId)

    override suspend fun ensureInitialized(): Result<Unit> =
        firestoreRepository.ensureUserProfile(userId, initialDisplayName, initialEmail)

    override suspend fun updateUserProfile(
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: String,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ): Result<Unit> = firestoreRepository.updateUserProfile(
        userId = userId,
        displayName = displayName,
        language = language,
        schoolLevel = schoolLevel,
        themeMode = themeMode,
        webSearchDefault = webSearchDefault,
        autoReadAloud = autoReadAloud,
        reasoningMode = reasoningMode
    )

    override fun observeConversations(): Flow<List<Conversation>> =
        firestoreRepository.observeConversations(userId)

    override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
        firestoreRepository.observeMessages(userId, conversationId)

    override suspend fun createConversation(
        title: String,
        space: AiSpace,
        lastPreview: String,
        webSearchEnabled: Boolean
    ): Result<String> = firestoreRepository.createConversation(
        userId = userId,
        title = title,
        space = space,
        lastPreview = lastPreview,
        webSearchEnabled = webSearchEnabled
    )

    override suspend fun appendMessage(
        conversationId: String,
        role: String,
        content: String,
        space: AiSpace,
        attachmentLabel: String?,
        attachmentMime: String?,
        webGrounded: Boolean,
        sourcesSummary: String?,
        newTitleIfFirst: String?
    ): Result<String> = firestoreRepository.appendMessage(
        userId = userId,
        conversationId = conversationId,
        role = role,
        content = content,
        space = space,
        attachmentLabel = attachmentLabel,
        attachmentMime = attachmentMime,
        webGrounded = webGrounded,
        sourcesSummary = sourcesSummary,
        newTitleIfFirst = newTitleIfFirst
    )

    override suspend fun deleteConversation(conversationId: String): Result<Unit> =
        firestoreRepository.deleteConversation(userId, conversationId)

    override fun observeFavorites(): Flow<List<FavoriteItem>> =
        firestoreRepository.observeFavorites(userId)

    override suspend fun addFavorite(
        title: String,
        content: String,
        space: AiSpace,
        tags: List<String>
    ): Result<String> = firestoreRepository.addFavorite(
        userId = userId,
        title = title,
        content = content,
        space = space,
        tags = tags
    )

    override suspend fun deleteFavorite(favoriteId: String): Result<Unit> =
        firestoreRepository.deleteFavorite(userId, favoriteId)

    override fun observeSearchHistory(): Flow<List<SearchHistoryEntry>> =
        firestoreRepository.observeSearchHistory(userId)

    override suspend fun addSearchHistory(
        query: String,
        summary: String,
        space: AiSpace
    ): Result<String> = firestoreRepository.addSearchHistory(
        userId = userId,
        query = query,
        summary = summary,
        space = space
    )

    override suspend fun deleteSearchHistory(searchId: String): Result<Unit> =
        firestoreRepository.deleteSearchHistory(userId, searchId)
}
