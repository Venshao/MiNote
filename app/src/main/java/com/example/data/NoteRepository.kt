package com.example.data

import kotlinx.coroutines.flow.Flow

class NoteRepository(private val noteDao: NoteDao) {
    val allNotes: Flow<List<NoteEntity>> = noteDao.getAllNotesFlow()

    suspend fun getNoteById(id: String): NoteEntity? {
        return noteDao.getNoteById(id)
    }

    suspend fun getNotesPage(limit: Int, offset: Int): List<NoteEntity> {
        return noteDao.getNotesPage(limit, offset)
    }

    suspend fun getNormalNoteIds(): List<String> {
        return noteDao.getNormalNoteIds()
    }

    suspend fun insert(note: NoteEntity) {
        noteDao.insertNote(note)
    }

    suspend fun insertNotes(notes: List<NoteEntity>) {
        noteDao.insertNotes(notes)
    }

    suspend fun deleteById(id: String) {
        noteDao.deleteNoteById(id)
    }

    suspend fun deleteAll() {
        noteDao.deleteAllNotes()
    }
}
