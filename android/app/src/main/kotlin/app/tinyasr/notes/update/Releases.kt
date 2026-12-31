package app.tinyasr.notes.update

import app.tinyasr.notes.language.DownloadException
import app.tinyasr.notes.language.DownloadProblem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A version like 0.12.0. */
class Version private constructor(private val numbers: List<Int>) : Comparable<Version> {
    override fun compareTo(other: Version): Int =
        (0 until maxOf(numbers.size, other.numbers.size))
            .map { numbers.getOrElse(it) { 0 }.compareTo(other.numbers.getOrElse(it) { 0 }) }
            .firstOrNull { it != 0 } ?: 0

    companion object {
        /** Null for anything else than numbers and dots. */
        fun parse(text: String): Version? = text.split('.').map { it.toIntOrNull() ?: return null }.let(::Version)
    }
}

/** A published version of the app: where it is, its size in bytes and its hash. */
@Serializable
data class Release(val version: String, val url: String, val bytes: Long, val sha256: String) {
    fun newerThan(installed: String): Boolean {
        val (new, old) = (Version.parse(version) ?: return false) to (Version.parse(installed) ?: return false)
        return new > old
    }
}

/** The releases on GitHub: [list] tells about them, and downloads begin with [downloads]. Blocks; call it off the main thread. */
class ReleaseSource(
    private val list: String = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100",
    private val downloads: String = "https://github.com/$REPOSITORY/releases/download/",
) {
    @Serializable
    private data class Entry(
        @SerialName("tag_name") val tag: String,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<Asset> = emptyList(),
    )

    @Serializable
    private data class Asset(val name: String, val size: Long, val digest: String? = null, @SerialName("browser_download_url") val url: String)

    /** Null if there is none. Throws IOException, also if the answer is not GitHub's. */
    fun newest(): Release? {
        val text = open(list) { connection -> connection.inputStream.use { it.readAtMost(LONGEST_LIST) } }
        return try {
            newest(text.decodeToString())
        } catch (e: SerializationException) {
            throw IOException("not a list of releases", e)
        }
    }

    /** The other apps have releases in the same place. */
    fun newest(list: String): Release? =
        json.decodeFromString<List<Entry>>(list)
            .filter { !it.draft && !it.prerelease && it.tag.startsWith(TAG) }
            .mapNotNull { entry ->
                val version = entry.tag.removePrefix(TAG)
                val app = entry.assets.find { it.name.endsWith(".apk") && it.url.startsWith(downloads) }
                val hash = app?.digest?.removePrefix("sha256:")?.takeIf(HASH::matches)
                val order = Version.parse(version)
                if (app == null || hash == null || order == null) null else order to Release(version, app.url, app.size, hash)
            }
            .maxByOrNull { it.first }
            ?.second

    /** Puts the app into [file] once it is complete and right. [progress] gets the bytes so far and may throw to stop. */
    fun download(release: Release, file: File, progress: (Long) -> Unit) {
        val folder = file.parentFile!!
        if (!folder.isDirectory && !folder.mkdirs()) throw DownloadException(DownloadProblem.STORAGE)
        // Android copies it once more to install it
        if (folder.usableSpace < release.bytes * 3) throw DownloadException(DownloadProblem.NO_SPACE)
        // a download that was cancelled may still be ending
        val part = storing { File.createTempFile("app", ".part", folder) }
        try {
            val hash = network { open(release.url) { fetch(it.inputStream, release.bytes, part, progress) } }
            if (hash != release.sha256) throw DownloadException(DownloadProblem.DAMAGED)
            if (!part.renameTo(file)) throw DownloadException(DownloadProblem.STORAGE)
        } finally {
            part.delete()
        }
    }

    private fun fetch(from: InputStream, bytes: Long, part: File, progress: (Long) -> Unit): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER)
        var at = 0L
        storing { FileOutputStream(part) }.use { to ->
            while (true) {
                progress(at)
                val n = from.read(buffer)
                if (n < 0) break
                at += n
                if (at > bytes) throw DownloadException(DownloadProblem.DAMAGED)
                hash.update(buffer, 0, n)
                storing { to.write(buffer, 0, n) }
            }
        }
        if (at < bytes) throw DownloadException(DownloadProblem.NETWORK)
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    private fun <T> open(url: String, use: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            return use(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun InputStream.readAtMost(bytes: Int): ByteArray {
        val all = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER)
        while (true) {
            val n = read(buffer)
            if (n < 0) return all.toByteArray()
            if (all.size() + n > bytes) throw IOException("too long")
            all.write(buffer, 0, n)
        }
    }

    private fun <T> network(work: () -> T): T = problem(DownloadProblem.NETWORK, work)

    private fun <T> storing(work: () -> T): T = problem(DownloadProblem.STORAGE, work)

    private fun <T> problem(problem: DownloadProblem, work: () -> T): T =
        try {
            work()
        } catch (e: DownloadException) {
            throw e
        } catch (e: IOException) {
            throw DownloadException(problem, e)
        }

    private companion object {
        const val REPOSITORY = "shahshahani-ee/TinyASR"
        const val TAG = "notes-v"
        const val TIMEOUT_MS = 20_000
        const val BUFFER = 64 shl 10
        const val LONGEST_LIST = 8 shl 20
        val HASH = Regex("[0-9a-f]{64}")
        val json = Json { ignoreUnknownKeys = true }
    }
}
