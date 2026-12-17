package com.example.data

import com.example.core.OperationType
import com.example.core.handleFirestoreError
import com.example.model.AiSpace
import com.example.model.ChatMessage
import com.example.model.Conversation
import com.example.model.FavoriteItem
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.SearchHistoryEntry
import com.example.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirestoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(expectedUserId: String): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Connexion Google requise avant d'accéder aux données.")
        check(uid == expectedUserId) { "Session utilisateur modifiée." }
        return uid
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            db.collection("users").document(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    handleFlowError(error, OperationType.GET, path, uid)
                }
        )
    }

    suspend fun ensureUserProfile(
        userId: String,
        displayName: String?,
        email: String?
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
            val existing = docRef.get().await()
            if (!existing.exists()) {
                val safeName = displayName?.trim()?.take(100)?.ifBlank { "Utilisateur YA FATOU" }
                    ?: "Utilisateur YA FATOU"
                val safeEmail = email?.trim()?.take(200)?.ifBlank { null }
                val payload = buildMap<String, Any> {
                    put("userId", uid)
                    put("displayName", safeName)
                    if (safeEmail != null) put("email", safeEmail)
                    put("language", "fr")
                    put("schoolLevel", SchoolLevel.LYCEE.name)
                    put("themeMode", "OBSIDIAN_NEON")
                    put("webSearchDefault", false)
                    put("autoReadAloud", false)
                    put("reasoningMode", ReasoningMode.BALANCED.name)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateUserProfile(
        userId: String,
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: String,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val safeName = displayName.trim().take(100).ifBlank { "Utilisateur YA FATOU" }
            val safeLang = language.trim().take(30).ifBlank { "fr" }
            val payload = mapOf(
                "displayName" to safeName,
                "language" to safeLang,
                "schoolLevel" to schoolLevel,
                "themeMode" to themeMode,
                "webSearchDefault" to webSearchDefault,
                "autoReadAloud" to autoReadAloud,
                "reasoningMode" to reasoningMode,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(uid).update(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/conversations"
        emitAll(
            db.collection("users").document(uid).collection("conversations")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Conversation::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                }
        )
    }

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/conversations/$conversationId/messages"
        emitAll(
            db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
                .collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun createConversation(
        userId: String,
        title: String,
        space: AiSpace,
        lastPreview: String,
        webSearchEnabled: Boolean
    ): Result<String> {
        val path = "users/$userId/conversations"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
                .collection("conversations").document()
            val payload = mapOf(
                "userId" to uid,
                "title" to title.trim().take(160).ifBlank { "Nouvelle conversation" },
                "space" to space.name,
                "lastPreview" to lastPreview.trim().take(500),
                "webSearchEnabled" to webSearchEnabled,
                "messageCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun appendMessage(
        userId: String,
        conversationId: String,
        role: String,
        content: String,
        space: AiSpace,
        attachmentLabel: String? = null,
        attachmentMime: String? = null,
        webGrounded: Boolean = false,
        sourcesSummary: String? = null,
        newTitleIfFirst: String? = null
    ): Result<String> {
        val path = "users/$userId/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId(userId)
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            val msgRef = convRef.collection("messages").document()

            val safeContent = content.trim().take(49_500).ifBlank { "..." }
            val msgPayload = mapOf(
                "userId" to uid,
                "role" to if (role == "model") "model" else "user",
                "content" to safeContent,
                "space" to space.name,
                "attachmentLabel" to attachmentLabel?.trim()?.take(200)?.ifBlank { null },
                "attachmentMime" to attachmentMime?.trim()?.take(100)?.ifBlank { null },
                "webGrounded" to webGrounded,
                "sourcesSummary" to sourcesSummary?.trim()?.take(2000)?.ifBlank { null },
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null } as Map<String, Any>

            msgRef.set(msgPayload).await()

            val convUpdate = buildMap<String, Any> {
                if (!newTitleIfFirst.isNullOrBlank()) {
                    put("title", newTitleIfFirst.trim().take(160))
                }
                put("space", space.name)
                put("lastPreview", safeContent.replace('\n', ' ').take(480))
                put("webSearchEnabled", webGrounded)
                put("messageCount", FieldValue.increment(1L))
                put("updatedAt", FieldValue.serverTimestamp())
            }
            convRef.update(convUpdate).await()
            Result.success(msgRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> {
        val path = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireUserId(userId)
            val convRef = db.collection("users").document(uid)
                .collection("conversations").document(conversationId)
            val messages = convRef.collection("messages").get().await()
            val batch = db.batch()
            messages.documents.forEach { doc -> batch.delete(doc.reference) }
            batch.delete(convRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeFavorites(userId: String): Flow<List<FavoriteItem>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/favorites"
        emitAll(
            db.collection("users").document(uid).collection("favorites")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FavoriteItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun addFavorite(
        userId: String,
        title: String,
        content: String,
        space: AiSpace,
        tags: List<String> = emptyList()
    ): Result<String> {
        val path = "users/$userId/favorites"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid).collection("favorites").document()
            val cleanTags = tags.map { it.trim().take(32) }.filter { it.isNotBlank() }.take(10)
            val payload = buildMap<String, Any> {
                put("userId", uid)
                put("title", title.trim().take(160).ifBlank { "Réponse enregistrée" })
                put("content", content.trim().take(49_500).ifBlank { "..." })
                put("space", space.name)
                if (cleanTags.isNotEmpty()) put("tags", cleanTags)
                put("createdAt", FieldValue.serverTimestamp())
            }
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteFavorite(userId: String, favoriteId: String): Result<Unit> {
        val path = "users/$userId/favorites/$favoriteId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid)
                .collection("favorites").document(favoriteId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeSearchHistory(userId: String): Flow<List<SearchHistoryEntry>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/search_history"
        emitAll(
            db.collection("users").document(uid).collection("search_history")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SearchHistoryEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                }
        )
    }

    suspend fun addSearchHistory(
        userId: String,
        query: String,
        summary: String,
        space: AiSpace
    ): Result<String> {
        val path = "users/$userId/search_history"
        return try {
            val uid = requireUserId(userId)
            val docRef = db.collection("users").document(uid)
                .collection("search_history").document()
            val payload = mapOf(
                "userId" to uid,
                "query" to query.trim().take(500).ifBlank { "Recherche" },
                "summary" to summary.trim().take(9500),
                "space" to space.name,
                "createdAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteSearchHistory(userId: String, searchId: String): Result<Unit> {
        val path = "users/$userId/search_history/$searchId"
        return try {
            val uid = requireUserId(userId)
            db.collection("users").document(uid)
                .collection("search_history").document(searchId)
                .delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun handleFlowError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        uid: String
    ): Nothing {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }
}
