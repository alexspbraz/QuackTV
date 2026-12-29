package app.quacktv

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.quacktv.core.UpdateCheck
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.coroutineContext

/**
 * Downloads a release's APK and hands it to Android's installer, which asks the user and refuses a file that is not
 * signed with the key of the installed app.
 */
object Updater {
    private const val MAX_BYTES = 300L * 1024 * 1024

    private fun folder(context: Context) = File(context.cacheDir, "update")

    /** Removes the downloaded file of [version]. */
    fun clear(context: Context, version: String) {
        File(folder(context), UpdateCheck.apk(version)).delete()
    }

    /** The checked file. Throws IOException when it cannot be had whole. [percent] is called as it arrives. */
    suspend fun download(context: Context, http: OkHttpClient, version: String, percent: (Int) -> Unit): File {
        val name = UpdateCheck.apk(version)
        fun request(file: String) = http.newCall(
            Request.Builder().url(UpdateCheck.download(version, file)).header("User-Agent", "QuackTV").build(),
        )
        val wanted = request("SHA256SUMS.txt").execute().use { response ->
            if (!response.isSuccessful) throw IOException("checksums: ${response.code}")
            UpdateCheck.checksum(response.peekBody(64L * 1024).string(), name) ?: throw IOException("no checksum")
        }
        folder(context).deleteRecursively()
        val file = File(folder(context).apply { mkdirs() }, name)
        val digest = MessageDigest.getInstance("SHA-256")
        request(name).execute().use { response ->
            if (!response.isSuccessful) throw IOException("apk: ${response.code}")
            val total = response.body.contentLength()
            var done = 0L
            response.body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        done += read
                        if (done > MAX_BYTES) throw IOException("too large")
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        if (total > 0) percent((done * 100 / total).toInt())
                    }
                }
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != wanted) {
            file.delete()
            throw IOException("checksum differs")
        }
        return file
    }

    /** Android asks to allow "unknown apps" for QuackTV the first time, then whether to update. */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.update", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
