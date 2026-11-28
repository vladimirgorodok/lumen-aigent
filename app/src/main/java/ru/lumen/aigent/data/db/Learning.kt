package ru.lumen.aigent.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * Эпизод обучения: пара «задача → ответ» из чатов с оценкой/правкой пользователя.
 * Из эпизодов строится датасет для рефлексии и будущего дообучения (LoRA).
 */
@Entity(tableName = "learning_episodes")
data class LearningEpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val userMessageId: Long,
    val assistantMessageId: Long,
    val userText: String,
    val assistantText: String,
    /** -1 = 👎, 0 = без оценки, 1 = 👍 */
    val rating: Int = 0,
    /** Правка пользователя: «как надо было ответить». */
    val correction: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * Предложение «рефлексии» (анализ эпизодов большой моделью):
 * новый навык или дополнение системного промпта. Пользователь принимает/отклоняет.
 */
@Entity(tableName = "learning_proposals")
data class LearningProposalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** "skill" | "prompt" */
    val type: String,
    val title: String,
    /** Для skill — инструкция (SKILL.md); для prompt — дополнение системного промпта. */
    val content: String,
    /** pending | accepted | rejected */
    val status: String = "pending",
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface LearningDao {

    @Insert
    suspend fun insertEpisode(e: LearningEpisodeEntity): Long

    @Query("SELECT * FROM learning_episodes WHERE assistantMessageId = :mid LIMIT 1")
    suspend fun episodeByAssistantMessage(mid: Long): LearningEpisodeEntity?

    @Query("UPDATE learning_episodes SET rating = :rating WHERE assistantMessageId = :mid")
    suspend fun rate(mid: Long, rating: Int)

    @Query("UPDATE learning_episodes SET correction = :correction, rating = 1 WHERE assistantMessageId = :mid")
    suspend fun correct(mid: Long, correction: String)

    @Query("SELECT * FROM learning_episodes ORDER BY createdAt DESC LIMIT :n")
    suspend fun recent(n: Int): List<LearningEpisodeEntity>

    @Query("SELECT COUNT(*) FROM learning_episodes")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM learning_episodes WHERE rating != 0 OR correction IS NOT NULL")
    suspend fun ratedCount(): Int

    // --- Предложения ---

    @Insert
    suspend fun insertProposal(p: LearningProposalEntity): Long

    @Query("SELECT * FROM learning_proposals WHERE status = 'pending' ORDER BY createdAt DESC")
    suspend fun pendingProposals(): List<LearningProposalEntity>

    @Query("UPDATE learning_proposals SET status = :status WHERE id = :pid")
    suspend fun setProposalStatus(pid: Long, status: String)

    @Query("SELECT COUNT(*) FROM learning_proposals WHERE status = 'pending'")
    suspend fun pendingCount(): Int
}
