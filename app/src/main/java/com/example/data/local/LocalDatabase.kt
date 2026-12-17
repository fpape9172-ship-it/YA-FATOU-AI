package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "local_conversations")
data class LocalConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val space: String,
    val lastPreview: String,
    val webSearchEnabled: Boolean,
    val messageCount: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

@Entity(tableName = "local_messages")
data class LocalMessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val space: String,
    val attachmentLabel: String?,
    val attachmentMime: String?,
    val webGrounded: Boolean,
    val sourcesSummary: String?,
    val createdAtMs: Long
)

@Entity(tableName = "local_favorites")
data class LocalFavoriteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val space: String,
    val tagsCsv: String,
    val createdAtMs: Long
)

@Entity(tableName = "local_search_history")
data class LocalSearchHistoryEntity(
    @PrimaryKey val id: String,
    val query: String,
    val summary: String,
    val space: String,
    val createdAtMs: Long
)

@Dao
interface LocalConversationDao {
    @Query("SELECT * FROM local_conversations ORDER BY updatedAtMs DESC")
    fun observeAll(): Flow<List<LocalConversationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LocalConversationEntity)

    @Query("SELECT * FROM local_conversations WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LocalConversationEntity?

    @Query("DELETE FROM local_conversations WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface LocalMessageDao {
    @Query("SELECT * FROM local_messages WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
    fun observeForConversation(conversationId: String): Flow<List<LocalMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: LocalMessageEntity)

    @Query("DELETE FROM local_messages WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)
}

@Dao
interface LocalFavoriteDao {
    @Query("SELECT * FROM local_favorites ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<LocalFavoriteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LocalFavoriteEntity)

    @Query("DELETE FROM local_favorites WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface LocalSearchHistoryDao {
    @Query("SELECT * FROM local_search_history ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<LocalSearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LocalSearchHistoryEntity)

    @Query("DELETE FROM local_search_history WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [
        LocalConversationEntity::class,
        LocalMessageEntity::class,
        LocalFavoriteEntity::class,
        LocalSearchHistoryEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class YaFatouLocalDatabase : RoomDatabase() {
    abstract fun conversationDao(): LocalConversationDao
    abstract fun messageDao(): LocalMessageDao
    abstract fun favoriteDao(): LocalFavoriteDao
    abstract fun searchHistoryDao(): LocalSearchHistoryDao

    companion object {
        @Volatile
        private var instance: YaFatouLocalDatabase? = null

        fun getInstance(context: Context): YaFatouLocalDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    YaFatouLocalDatabase::class.java,
                    "ya_fatou_local.db"
                ).build().also { instance = it }
            }
        }
    }
}
