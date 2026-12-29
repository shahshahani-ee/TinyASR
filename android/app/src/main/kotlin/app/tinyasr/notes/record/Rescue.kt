package app.tinyasr.notes.record

import android.media.MediaMetadataRetriever
import android.util.Log
import app.tinyasr.notes.TAG
import app.tinyasr.notes.language.Catalog
import app.tinyasr.notes.note.NoteRepository
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Brings back notes that were being recorded when the app or the phone died, before [startedAt]. */
suspend fun rescueUnfinished(notes: NoteRepository, transcriber: Transcriber, catalog: Catalog, startedAt: Long) {
    for (note in notes.unfinished().filter { it.createdAt < startedAt }) {
        val recorded = withContext(Dispatchers.IO) { notes.audio(note.id).length() > 0 }
        if (!recorded) {
            notes.purge(note.id)
            continue
        }
        val durationMs =
            withContext(Dispatchers.IO) {
                if (notes.unfinishedAudio(note.id).exists()) Recorder.finishAudio(notes, note.id)
                duration(notes.audio(note.id))
            }
        Log.i(TAG, "note ${note.id} rescued: $durationMs ms")
        notes.recorded(note.id, durationMs)
        catalog.language(note.language)?.let { transcriber.transcribe(note.id, it) }
    }
}

/** 0 if it can't be told; the sound is kept all the same. */
private fun duration(audio: File): Long {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(audio.path)
        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
    } catch (e: RuntimeException) { // what it throws for a file it can't read
        Log.w(TAG, "no duration in ${audio.name}", e)
        0
    } finally {
        reader.release()
    }
}
