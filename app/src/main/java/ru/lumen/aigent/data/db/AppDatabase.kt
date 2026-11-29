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
    /** Закреплённый чат отображается сверху списка сессий. */
    val pinned: Boolean = false,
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
    /** Data-URL картинок-вложений (JSON-массив) для отображения в истории. */
    val imagesJson: String? = null,
    /** Токены запроса/ответа (если сервер вернул usage). */
    val tokensIn: Int = 0,
    val tokensOut: Int = 0,
    /** Стоимость сообщения в ₽ (по ценам модели). */
    val costRub: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM conversations ORDER BY pinned DESC, updatedAt DESC")
    suspend fun conversations(): List<ConversationEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :cid ORDER BY createdAt ASC")
    suspend fun messages(cid: Long): List<MessageEntity>

    @Insert
    suspend fun insertConversation(c: ConversationEntity): Long

    @Insert
    suspend fun insertMessage(m: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun messageById(id: Long): MessageEntity?

    /** Обновляет текст сообщения (правка своих сообщений). */
    @Query("UPDATE messages SET content = :content WHERE id = :id")
    suspend fun updateMessageContent(id: Long, content: String)

    /** Удаляет сообщения диалога после указанной метки времени (для повторной генерации). */
    @Query("DELETE FROM messages WHERE conversationId = :cid AND createdAt >= :ts")
    suspend fun deleteMessagesFrom(cid: Long, ts: Long)

    /** Удаляет конкретные сообщения по id (правка + повторный ответ). */
    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteMessagesByIds(ids: List<Long>)

    /** Очищает историю диалога, сохраняя сам чат и его настройки. */
    @Query("DELETE FROM messages WHERE conversationId = :cid")
    suspend fun clearMessages(cid: Long)

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :cid")
    suspend fun setPinned(cid: Long, pinned: Boolean)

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
    version = 5,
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
