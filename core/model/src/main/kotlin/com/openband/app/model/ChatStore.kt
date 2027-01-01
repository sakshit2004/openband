package com.openband.app.model

import kotlinx.coroutines.flow.Flow

/** One stored chat message. [body] is JSON that only :ai reads. */
data class ChatRow(val timeMs: Long, val body: String, val id: Long = 0)

/** Implemented by :band. Kept like the journal, never pruned. Backups and [SampleStore.deleteEverything] cover it too. */
interface ChatStore {
    /** Returns the stored id. Ids only go up. */
    suspend fun addChat(row: ChatRow): Long
    /** Does nothing when the row is gone. */
    suspend fun updateChat(id: Long, body: String)
    /** The newest [latest] rows, oldest first. Emits again after every change, including a restore. */
    fun chat(latest: Int): Flow<List<ChatRow>>
    suspend fun clearChat()
}
