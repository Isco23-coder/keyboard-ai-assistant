package com.zarni.sskeyboard

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/** Self-update from the repo's release/ folder: version.json + ss-keyboard.apk (SHA-256 verified). */
object Updater {
    private const val BASE = "https://raw.githubusercontent.com/Isco23-coder/keyboard-ai-assistant/main/release/"
    private val main = Handler(Looper.getMainLooper())

    class Info(val versionCode: Int, val versionName: String, val sha256: String, val notes: String, val base: String = BASE)

    /**
     * raw.githubusercontent.com caches "main" for several minutes per region, so a phone can keep
     * seeing the old version after a release. Ask the GitHub API for the newest commit and read the
     * files from that exact commit instead; those URLs never go stale.
     */
    private fun latestBase(): String = try {
        val c = URL("https://api.github.com/repos/Isco23-coder/keyboard-ai-assistant/commits/main").openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 10000
        c.setRequestProperty("Accept", "application/vnd.github.sha")
        val sha = if (c.responseCode == 200) c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8).trim() else ""
        if (Regex("[0-9a-f]{40}").matches(sha)) "https://raw.githubusercontent.com/Isco23-coder/keyboard-ai-assistant/$sha/release/" else BASE
    } catch (e: Exception) { BASE }

    fun check(onResult: (Info?, String?) -> Unit) = thread {
        try {
            val base = latestBase()
            val j = JSONObject(get(base, "version.json").toString(Charsets.UTF_8))
            val info = Info(j.getInt("versionCode"), j.optString("versionName"), j.getString("sha256").lowercase(), j.optString("notes"), base)
            main.post { onResult(if (info.versionCode > BuildConfig.VERSION_CODE) info else null, null) }
        } catch (e: Exception) {
            main.post { onResult(null, "Couldn't check for updates. Check your connection.") }
        }
    }

    fun downloadAndInstall(ctx: Context, info: Info, onStatus: (String) -> Unit) = thread {
        try {
            val bytes = get(info.base, "ss-keyboard.apk")
            val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (sum != info.sha256) { main.post { onStatus("Download didn't match its checksum. Try again.") }; return@thread }
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            val f = File(dir, "ss-keyboard.apk").also { it.writeBytes(bytes) }
            main.post {
                if (!ctx.packageManager.canRequestPackageInstalls()) {
                    onStatus("Allow installs from SS Keyboard, then tap Update again.")
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
                } else {
                    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                    onStatus("Installing…")
                }
            }
        } catch (e: Exception) { main.post { onStatus("Update download failed. Try again.") } }
    }

    private fun get(base: String, name: String): ByteArray {
        val c = URL(base + name + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        if (c.responseCode != 200) throw RuntimeException("HTTP ${c.responseCode}")
        return c.inputStream.use { it.readBytes() }
    }
}
