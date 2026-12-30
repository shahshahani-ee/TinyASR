package app.tinyasr.notes.language

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Why a language could not be downloaded; each has its own explanation in strings.xml. */
enum class DownloadProblem { NETWORK, DAMAGED, NO_SPACE, STORAGE }

class DownloadException(val problem: DownloadProblem, cause: Throwable? = null) : IOException(problem.name, cause)

/** Language models on disk, in files ending in [suffix]: downloading, checking and removing them. Blocks; call it off the main thread. */
class ModelStore(
    private val dir: File,
    private val baseUrl: String,
    private val retryPauseMs: Long = 1_000,
    private val suffix: String = ".tzf",
) {
    fun file(model: Catalog.Model) = File(dir, model.id + suffix)

    /** A model gets its final name only once complete, so being there is being usable. */
    fun installed(model: Catalog.Model) = file(model).isFile

    fun remove(model: Catalog.Model) {
        file(model).delete()
        part(model).delete()
    }

    private fun part(model: Catalog.Model) = File(dir, "${model.id}$suffix.gz.part")

    /**
     * Downloads, checks and unpacks [model]; a part left by an earlier try is continued. [progress] gets the bytes there
     * so far and may throw to stop.
     */
    fun download(model: Catalog.Model, progress: (Long) -> Unit) {
        if (!dir.isDirectory && !dir.mkdirs()) throw DownloadException(DownloadProblem.STORAGE)
        // the download and what it unpacks to are there at the same time
        if (dir.usableSpace < model.bytes * 3) throw DownloadException(DownloadProblem.NO_SPACE)
        val part = part(model)
        if (part.length() > model.bytes) part.delete() // of another version of the model
        fetch(model, part, progress)
        if (blobHash(part) != model.blob) {
            part.delete()
            throw DownloadException(DownloadProblem.DAMAGED)
        }
        val unpacked = File(dir, "${model.id}$suffix.tmp")
        storing {
            GZIPInputStream(part.inputStream().buffered()).use { from ->
                FileOutputStream(unpacked).use { to ->
                    from.copyTo(to)
                    to.fd.sync()
                }
            }
            if (!unpacked.renameTo(file(model))) throw IOException("rename")
        }
        part.delete()
    }

    private fun fetch(model: Catalog.Model, part: File, progress: (Long) -> Unit) {
        var failures = 0
        while (part.length() < model.bytes) {
            val before = part.length()
            progress(before) // may stop it, also when nothing arrives
            try {
                fetchRest(model, part, progress)
            } catch (e: DownloadException) {
                if (e.problem != DownloadProblem.NETWORK) throw e
                failures = if (part.length() > before) 1 else failures + 1
                if (failures >= ATTEMPTS) throw e
                Thread.sleep(retryPauseMs)
            }
        }
        progress(part.length())
    }

    private fun fetchRest(model: Catalog.Model, part: File, progress: (Long) -> Unit) {
        val have = part.length()
        val connection = network { URL("$baseUrl/${model.id}$suffix.gz").openConnection() as HttpURLConnection }
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Range", "bytes=$have-${model.bytes - 1}")
            // the bytes counted are those of the file, not of a transfer that is compressed again
            connection.setRequestProperty("Accept-Encoding", "identity")
            network { if (connection.responseCode != HttpURLConnection.HTTP_PARTIAL) throw IOException("HTTP ${connection.responseCode}") }
            val body = network { connection.inputStream }
            val buffer = ByteArray(BUFFER)
            var at = have
            storing { FileOutputStream(part, true) }.use { out ->
                while (at < model.bytes) {
                    progress(at)
                    val n = network { body.read(buffer) }
                    if (n < 0) throw DownloadException(DownloadProblem.NETWORK)
                    storing { out.write(buffer, 0, n) }
                    at += n
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> network(work: () -> T): T = problem(DownloadProblem.NETWORK, work)

    private fun <T> storing(work: () -> T): T = problem(DownloadProblem.STORAGE, work)

    private fun <T> problem(problem: DownloadProblem, work: () -> T): T =
        try {
            work()
        } catch (e: IOException) {
            throw DownloadException(problem, e)
        }

    companion object {
        private const val TIMEOUT_MS = 20_000
        private const val BUFFER = 64 shl 10

        /** Failures in a row, without anything arriving, before giving up. */
        private const val ATTEMPTS = 3

        fun url(commit: String, repository: String = "tinyasr") = "https://raw.githubusercontent.com/dkaraush/$repository/$commit/models"

        /** The hash git gives a file with these contents. */
        fun blobHash(file: File): String {
            val hash = MessageDigest.getInstance("SHA-1")
            hash.update("blob ${file.length()}\u0000".toByteArray())
            file.inputStream().use { input ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    hash.update(buffer, 0, n)
                }
            }
            return hash.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
