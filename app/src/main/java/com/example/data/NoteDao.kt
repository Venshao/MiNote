package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes WHERE status = 'normal' ORDER BY stickyTime DESC, modifyDate DESC")
    fun getAllNotesFlow(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes")
    suspend fun getAllNotesSnapshot(): List<NoteEntity>

    @Query(
        "SELECT * FROM notes WHERE status = 'normal' " +
            "ORDER BY stickyTime DESC, modifyDate DESC LIMIT :limit OFFSET :offset"
    )
    suspend fun getNotesPage(limit: Int, offset: Int): List<NoteEntity>

    /** 导出前快照 id 列表，避免 OFFSET 分页在并发写入时漏条/重复。 */
    @Query(
        "SELECT id FROM notes WHERE status = 'normal' " +
            "ORDER BY stickyTime DESC, modifyDate DESC"
    )
    suspend fun getNormalNoteIds(): List<String>

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: String): NoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNotes(notes: List<NoteEntity>)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNoteById(id: String)

    @Query("DELETE FROM notes")
    suspend fun deleteAllNotes()
}
