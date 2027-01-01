package com.todoapp.android.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object UpdateManager {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun downloadAndInstall(
        context: Context,
        baseUrl: String,
        apkPath: String,
        apiKey: String,
        expectedSha256: String = "",
    ): Result<Unit> = runCatching {
        val cleanExpected = expectedSha256.trim().lowercase()
        if (cleanExpected.length != 64 || !cleanExpected.all { it in "0123456789abcdef" }) {
            throw IOException("Missing or invalid apk_sha256 digest from server")
        }
        val url = baseUrl.trim().trimEnd('/') + apkPath
        val apkFile = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val out = File(dir, "todo-app-update.apk")
            val rb = Request.Builder().url(url).get()
            if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer ${apiKey.trim()}")
            client.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Download failed: HTTP ${resp.code}")
                val body = resp.body ?: throw IOException("Empty APK body")
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                out.outputStream().use { os ->
                    val buf = ByteArray(16384)
                    val ins = body.byteStream()
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        os.write(buf, 0, n)
                    }
                }
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (actualSha != cleanExpected) {
                    out.delete()
                    throw IOException("APK SHA-256 mismatch (expected ${cleanExpected.take(12)}…, got ${actualSha.take(12)}…)")
                }
            }
            out
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
