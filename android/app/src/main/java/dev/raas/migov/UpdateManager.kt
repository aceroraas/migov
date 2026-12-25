package dev.raas.migov

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class GithubUpdate(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val required: Boolean = false,
    val notes: String = ""
)

data class UpdateCheckResult(val update: GithubUpdate? = null, val error: String? = null)

/**
 * Government-controlled updates hosted on GitHub Releases.
 * The relay only forwards the signed approval event; APK downloads happen directly from GitHub,
 * with SHA-256 + signing-certificate verification, retry caps and anti-downgrade checks.
 */
object UpdateManager {
    private const val PREFS = "migov_update"
    private const val REPO = "aceroraas/migov"
    const val MAX_ATTEMPTS = 5
    private val HEX64 = Regex("[0-9a-f]{64}")

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun currentVersionCode(context: Context): Long = try {
        val pm = context.packageManager
        val info = pm.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (_: Exception) {
        0L
    }

    fun currentVersionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    private fun parseUpdateJson(text: String): GithubUpdate? {
        return try {
        val obj = AppJson.parseToJsonElement(text) as? JsonObject ?: return null
        val versionCode = (obj["versionCode"] as? JsonPrimitive)?.longOrNull ?: return null
        val versionName = obj.str("versionName").trim()
        val apkUrl = obj.str("apkUrl").trim()
        val sha256 = obj.str("sha256").trim().lowercase()
        val required = (obj["required"] as? JsonPrimitive)?.booleanOrNull ?: false
        val notes = obj.str("notes").take(500)
        if (versionCode <= 0 || versionCode > 1_000_000L) return null
        if (versionName.isBlank() || versionName.length > 40) return null
        if (!apkUrl.startsWith("https://github.com/") || apkUrl.length > 500) return null
        if (!HEX64.matches(sha256)) return null
        GithubUpdate(versionCode, versionName, apkUrl, sha256, required, notes)
        } catch (_: Exception) {
            null
        }
    }

    /** Latest GitHub app release that includes a machine-readable migov-update.json asset. */
    suspend fun fetchLatestRelease(): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
                .followRedirects(true)
                .build()
            val apiReq = Request.Builder()
                .url("https://api.github.com/repos/$REPO/releases?per_page=20")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MIGOV-Android")
                .build()
            val releasesText = client.newCall(apiReq).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext UpdateCheckResult(error = "github_http_${resp.code}")
                resp.body?.string().orEmpty()
            }
            val releases = AppJson.parseToJsonElement(releasesText) as? JsonArray
                ?: return@withContext UpdateCheckResult(error = "invalid_update_manifest")
            for (el in releases) {
                val rel = el as? JsonObject ?: continue
                val draft = (rel["draft"] as? JsonPrimitive)?.booleanOrNull ?: false
                val pre = (rel["prerelease"] as? JsonPrimitive)?.booleanOrNull ?: false
                val tag = rel.str("tag_name")
                if (draft || pre || !tag.startsWith("v")) continue
                val assets = rel["assets"] as? JsonArray ?: continue
                val manifestAsset = assets.mapNotNull { it as? JsonObject }.firstOrNull { it.str("name") == "migov-update.json" }
                if (manifestAsset == null) continue
                val manifestUrl = manifestAsset.str("browser_download_url")
                if (!manifestUrl.startsWith("https://github.com/")) continue
                val manifestReq = Request.Builder().url(manifestUrl).header("User-Agent", "MIGOV-Android").build()
                val manifestText = client.newCall(manifestReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    resp.body?.string()
                } ?: continue
                val update = parseUpdateJson(manifestText) ?: continue
                return@withContext UpdateCheckResult(update = update, error = null)
            }
            UpdateCheckResult(error = "no_update_manifest")
        } catch (_: Exception) {
            UpdateCheckResult(error = "github_unavailable")
        }
    }

    fun localStatus(context: Context, targetVersionCode: Long): Pair<String, String> {
        if (currentVersionCode(context) >= targetVersionCode && targetVersionCode > 0) return "INSTALLED" to ""
        val p = prefs(context)
        if (p.getLong("versionCode", -1L) != targetVersionCode) return "DOWNLOADING" to ""
        return (p.getString("status", "") ?: "").ifBlank { "DOWNLOADING" } to (p.getString("detail", "") ?: "")
    }

    fun markStatus(context: Context, versionCode: Long, status: String, detail: String = "") {
        val p = prefs(context)
        val editor = p.edit()
        if (p.getLong("versionCode", -1L) != versionCode) {
            editor.putLong("versionCode", versionCode)
            editor.putInt("failCount", 0)
            editor.remove("apkPath")
        }
        editor.putString("status", status)
        editor.putString("detail", detail.take(200))
        editor.apply()
    }

    fun failCount(context: Context, versionCode: Long): Int {
        val p = prefs(context)
        return if (p.getLong("versionCode", -1L) == versionCode) p.getInt("failCount", 0) else 0
    }

    fun incrementFailure(context: Context, versionCode: Long): Int {
        val p = prefs(context)
        val count = failCount(context, versionCode) + 1
        val editor = p.edit()
        if (p.getLong("versionCode", -1L) != versionCode) {
            editor.putLong("versionCode", versionCode)
            editor.remove("apkPath")
        }
        editor.putInt("failCount", count)
        editor.apply()
        return count
    }

    fun resetFailure(context: Context, versionCode: Long) {
        val p = prefs(context)
        val editor = p.edit()
        if (p.getLong("versionCode", -1L) == versionCode) editor.putInt("failCount", 0)
        if (p.getString("status", "") == "FAILED") {
            editor.putString("status", "DOWNLOADING")
            editor.putString("detail", "")
        }
        editor.apply()
    }

    fun apkPath(context: Context, versionCode: Long): String = File(updatesDir(context), "migov-$versionCode.apk").absolutePath

    private fun updatesDir(context: Context): File = File(context.filesDir, "updates").apply { mkdirs() }

    /** Schedules a single download; never auto-retries a version already marked FAILED. */
    fun ensureDownloadScheduled(context: Context, update: ApprovedUpdate, force: Boolean = false): Boolean {
        val current = currentVersionCode(context)
        if (update.versionCode <= current) return false
        val p = prefs(context)
        val (status, _) = localStatus(context, update.versionCode)
        if (status == "READY" || status == "INSTALLED") return false
        // A failed version never auto-loops; the user/Government retries manually from Ajustes.
        if (!force && status == "FAILED") return false
        if (!force && p.getLong("scheduledVersion", -1L) == update.versionCode) return false
        if (!update.apkUrl.startsWith("https://github.com/") || !HEX64.matches(update.sha256)) {
            markStatus(context, update.versionCode, "FAILED", "invalid_update_manifest")
            return false
        }
        if (force) resetFailure(context, update.versionCode)
        p.edit().putLong("scheduledVersion", update.versionCode).apply()
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val data = workDataOf(
            "versionCode" to update.versionCode,
            "versionName" to update.versionName,
            "apkUrl" to update.apkUrl,
            "sha256" to update.sha256
        )
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setInputData(data)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag("migov-update")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "migov-update-${update.versionCode}",
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
        markStatus(context, update.versionCode, "DOWNLOADING", "")
        return true
    }

    fun canInstallPackages(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openUnknownSourcesSettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun installIntent(context: Context, apkPath: String): Intent? = try {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(apkPath))
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    } catch (_: Exception) {
        null
    }

    /** Returns true if the installer was opened; false if the user must allow unknown sources first. */
    fun launchInstall(context: Context, apkPath: String): Boolean {
        if (!File(apkPath).exists()) return false
        if (!canInstallPackages(context)) {
            openUnknownSourcesSettings(context)
            return false
        }
        val intent = installIntent(context, apkPath) ?: return false
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun notifyReady(context: Context, versionCode: Long, versionName: String, apkPath: String) {
        try {
            Notifier.ensureChannels(context)
            val lang = runCatching { LocalStore(context).load().language }.getOrDefault("es")
            val install = installIntent(context, apkPath)
            val pi = if (install != null) {
                PendingIntent.getActivity(context, versionCode.toInt(), install, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            } else null
            val notif = NotificationCompat.Builder(context, Notifier.CHANNEL_UPDATES)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(t(lang, "Actualización MIGOV $versionName lista", "Atualização MIGOV $versionName pronta"))
                .setContentText(t(lang, "Toca para instalar la versión aprobada por Gobierno.", "Toque para instalar a versão aprovada pelo Governo."))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            ) {
                NotificationManagerCompat.from(context).notify(Notifier.UPDATE_NOTIF_ID, notif)
            }
        } catch (_: Exception) {
        }
    }

    fun sha256File(file: File): String = try {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        ""
    }

    @Suppress("DEPRECATION")
    private fun certDigest(context: Context, apkPath: String? = null): ByteArray? = try {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = if (apkPath == null) pm.getPackageInfo(context.packageName, flags) else pm.getPackageArchiveInfo(apkPath, flags)
        val sig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info?.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            info?.signatures?.firstOrNull()?.toByteArray()
        }
        sig
    } catch (_: Exception) {
        null
    }

    fun sameSignature(context: Context, apkPath: String): Boolean {
        val a = certDigest(context) ?: return false
        val b = certDigest(context, apkPath) ?: return false
        return a.contentEquals(b)
    }
}
