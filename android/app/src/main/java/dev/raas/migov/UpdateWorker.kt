package dev.raas.migov

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Downloads an approved APK from GitHub directly (resumable), verifies SHA-256 + signature. */
class UpdateWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val versionCode = inputData.getLong("versionCode", 0L)
        val versionName = inputData.getString("versionName").orEmpty()
        val apkUrl = inputData.getString("apkUrl").orEmpty()
        val sha256 = inputData.getString("sha256").orEmpty().lowercase()
        if (versionCode <= 0 || !apkUrl.startsWith("https://github.com/") || !Regex("[0-9a-f]{64}").matches(sha256)) {
            return@withContext Result.failure()
        }
        if (UpdateManager.currentVersionCode(context) >= versionCode) {
            UpdateManager.markStatus(context, versionCode, "INSTALLED", "")
            return@withContext Result.success()
        }
        if (UpdateManager.failCount(context, versionCode) >= UpdateManager.MAX_ATTEMPTS) {
            UpdateManager.markStatus(context, versionCode, "FAILED", "retry_limit")
            return@withContext Result.failure()
        }
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val target = File(dir, "migov-$versionCode.apk")
        val part = File(dir, "migov-$versionCode.apk.part")
        if (target.exists() && UpdateManager.sha256File(target) == sha256) {
            UpdateManager.markStatus(context, versionCode, "READY", "")
            UpdateManager.notifyReady(context, versionCode, versionName, target.absolutePath)
            (context as? MigovApp)?.repo?.refresh()
            return@withContext Result.success()
        }
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
            val existing = if (part.exists()) part.length() else 0L
            val builder = Request.Builder().url(apkUrl).header("User-Agent", "MIGOV-Android")
            if (existing > 0) builder.header("Range", "bytes=$existing-")
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("http_${resp.code}")
                val append = existing > 0 && resp.code == 206
                if (!append && part.exists()) part.delete()
                val body = resp.body ?: throw IOException("empty_body")
                FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input -> input.copyTo(out) }
                }
            }
            if (part.length() > 200L * 1024 * 1024) {
                part.delete()
                throw IOException("too_large")
            }
            if (UpdateManager.sha256File(part) != sha256) {
                part.delete()
                UpdateManager.markStatus(context, versionCode, "FAILED", "hash_mismatch")
                return@withContext Result.failure()
            }
            if (!UpdateManager.sameSignature(context, part.absolutePath)) {
                part.delete()
                UpdateManager.markStatus(context, versionCode, "FAILED", "signature_mismatch")
                (context as? MigovApp)?.repo?.refresh()
                return@withContext Result.failure()
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            UpdateManager.markStatus(context, versionCode, "READY", "")
            UpdateManager.notifyReady(context, versionCode, versionName, target.absolutePath)
            (context as? MigovApp)?.repo?.refresh()
            Result.success()
        } catch (_: Exception) {
            val failures = UpdateManager.incrementFailure(context, versionCode)
            if (failures >= UpdateManager.MAX_ATTEMPTS) {
                UpdateManager.markStatus(context, versionCode, "FAILED", "retry_limit")
                (context as? MigovApp)?.repo?.refresh()
                Result.failure()
            } else {
                UpdateManager.markStatus(context, versionCode, "DOWNLOADING", "retry_$failures")
                (context as? MigovApp)?.repo?.refresh()
                Result.retry()
            }
        }
    }
}
