package pl.maniak.wikidiary.feature.aichat

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "ai_chat_message")
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val isUser: Boolean,
    val text: String,
)

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM ai_chat_message ORDER BY id")
    fun observe(): Flow<List<ChatMessage>>

    @Query("SELECT * FROM ai_chat_message ORDER BY id")
    suspend fun getAll(): List<ChatMessage>

    @Insert
    suspend fun insert(message: ChatMessage)

    @Query("DELETE FROM ai_chat_message")
    suspend fun clear()

    @Query("DELETE FROM ai_chat_message WHERE id = (SELECT MAX(id) FROM ai_chat_message)")
    suspend fun deleteLast()
}
