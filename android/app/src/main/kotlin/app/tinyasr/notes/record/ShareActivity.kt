package app.tinyasr.notes.record

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Bundle
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import app.tinyasr.notes.MainActivity
import app.tinyasr.notes.R
import app.tinyasr.notes.TAG
import app.tinyasr.notes.audio.SoundReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Stands in the share menu of other apps. It hands what they share on to the app itself, which otherwise would open a
 * second time inside of the other app.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sounds = shared(intent)
        if (sounds.isEmpty() || !handOn(sounds)) Toast.makeText(this, R.string.shared_unreadable, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun shared(intent: Intent): List<Uri> =
        when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).anything()
            else -> emptyList()
        }.filter { it.isForeign(this) }

    private fun handOn(sounds: List<Uri>): Boolean {
        val clip = ClipData.newRawUri(null, sounds.first())
        sounds.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        val intent =
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.SHARED)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = clip
        return try {
            startActivity(intent)
            true
        } catch (e: SecurityException) { // the other app didn't allow to read it
            Log.w(TAG, "shared sound not allowed", e)
            false
        }
    }
}

/** Before Android 14 nobody looks at what is in the list. */
private fun List<*>?.anything() = orEmpty().filterIsInstance<Uri>()

/** Only what another app offers: never a file of this app that somebody else names. */
private fun Uri.isForeign(context: Context) = scheme == "content" && authority?.substringAfter('@')?.startsWith(context.packageName) == false

/** The sounds that [ShareActivity] put into [intent]. */
fun sharedSounds(context: Context, intent: Intent): List<SharedSound> {
    val clip = intent.clipData ?: return emptyList()
    val app = context.applicationContext
    return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.filter { it.isForeign(app) }.map { uri -> SharedSound { goOn -> read(app, uri, goOn) } }
}

private fun read(context: Context, uri: Uri, goOn: () -> Unit): SoundReader {
    val file = context.contentResolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("nothing there")
    file.use {
        if (!it.isSeekable()) return copied(context, it, goOn)
        return SoundReader { sound ->
            if (it.declaredLength < 0) sound.setDataSource(it.fileDescriptor) else sound.setDataSource(it.fileDescriptor, it.startOffset, it.declaredLength)
        }
    }
}

private fun AssetFileDescriptor.isSeekable() =
    try {
        Os.lseek(fileDescriptor, startOffset, OsConstants.SEEK_SET)
        true
    } catch (_: ErrnoException) {
        false
    }

/** Some apps send sound like water from a pipe, but reading it needs going back and forth. */
private fun copied(context: Context, file: AssetFileDescriptor, goOn: () -> Unit): SoundReader {
    val copy = File.createTempFile("shared", null, context.cacheDir)
    try {
        FileInputStream(file.fileDescriptor).use { from ->
            copy.outputStream().use { to ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    goOn()
                    val n = from.read(buffer)
                    if (n < 0) break
                    if (copy.usableSpace < Recorder.LEAST_SPACE || copy.length() > LONGEST_COPY) throw IOException("too much")
                    to.write(buffer, 0, n)
                }
            }
        }
        return SoundReader(copy)
    } finally {
        copy.delete() // what is open can still be read
    }
}

/** A pipe could go on for ever. */
private const val LONGEST_COPY = 2L shl 30
