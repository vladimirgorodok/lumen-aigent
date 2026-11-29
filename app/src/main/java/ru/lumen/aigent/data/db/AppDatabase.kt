package ru.lumen.aigent.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import ru.lumen.aigent.domain.model.Role

/** Диалог. */
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "Новый диалог",
    val providerId: String = "",
    val modelId: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Системный промпт только для этого чата (null = глобальный). */
    val systemPrompt: String? = null,
    /** Temperature этого чата (null = из модели/глобальная). */
    val temperature: Double? = null,
    /** Max tokens этого чата (null = из модели/глобальный). */
    val maxTokens: Int? = null,
)

/** Сообщение в диалоге. */
@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String,
    val content: String,
    val toolCallId: String? = null,
    val toolCallsJson: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    suspend fun conversations(): List<ConversationEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY createdAt ASC")
    suspend fun messages(cid: Long): List<MessageEntity>

    @Insert
    suspend fun insertConversation(c: ConversationEntity): Long

    @Insert
    suspend fun insertMessage(m: MessageEntity): Long

    @Query("UPDATE conversations SET updatedAt = :ts, title = COALESCE(NULLIF(title, 'Новый диалог'), :title) WHERE id = :cid")
    suspend fun touchConversation(cid: Long, ts: Long, title: String)

    /** Обновляет настройки отдельного чата. */
    @Query("UPDATE conversations SET systemPrompt = :systemPrompt, temperature = :temperature, maxTokens = :maxTokens, providerId = :providerId, modelId = :modelId WHERE id = :cid")
    suspend fun updateChatSettings(
        cid: Long,
        systemPrompt: String?,
        temperature: Double?,
        maxTokens: Int?,
        providerId: String,
        modelId: String,
    )

    @Query("DELETE FROM conversations WHERE id = :cid")
    suspend fun deleteConversation(cid: Long)

    @Query("DELETE FROM messages WHERE conversationId = :cid")
    suspend fun deleteMessages(cid: Long)
}

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        LearningEpisodeEntity::class,
        LearningProposalEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun learningDao(): LearningDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: android.content.Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "lumen.db",
                )
                    // v0.x: при смене схемы история пересоздаётся (приложение ещё не в релизе)
                    .fallbackToDestructiveMigration()
                    .build().also { instance = it }
            }
    }
}
