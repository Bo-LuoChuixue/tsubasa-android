package com.tsubasa.mobile

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Self-update: fetch a manifest, compare versionCodes, download the APK,
 * verify its SHA-256, and hand it to the system installer through a
 * PackageInstaller session.
 *
 * Two manifest shapes are understood:
 *  - this project's update.json:
 *      {"versionCode":10001,"versionName":"1.0.1","url":"https://.../app.apk","sha256":"...","size":123,"notes":"..."}
 *  - GitHub's /releases/latest API: tag_name, body, assets[].browser_download_url,
 *    assets[].digest ("sha256:..."). versionCode is derived from the tag (1.2.3 -> 10203).
 */
object UpdateManager {
    data class Info(
        val versionName: String,
        val versionCode: Long,
        val url: String,
        val sha256: String,
        val notes: String,
        val size: Long
    )

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun currentVersionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    fun currentVersionCode(ctx: Context): Long = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    } catch (e: Exception) {
        0L
    }

    fun isNewer(ctx: Context, info: Info): Boolean {
        val cur = currentVersionCode(ctx)
        if (info.versionCode > 0 && cur > 0) return info.versionCode > cur
        return compareVersion(info.versionName, currentVersionName(ctx)) > 0
    }

    /** "1.2.3" -> 10203, the same scheme the app's versionCode uses. */
    fun versionCodeOf(name: String): Long {
        val parts = name.trim().removePrefix("v").substringBefore('-').substringBefore('+').split('.')
        val major = parts.getOrNull(0)?.toLongOrNull() ?: 0
        val minor = parts.getOrNull(1)?.toLongOrNull() ?: 0
        val patch = parts.getOrNull(2)?.toLongOrNull() ?: 0
        return major * 10000 + minor * 100 + patch
    }

    fun compareVersion(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").substringBefore('-').split('.').mapNotNull { it.toIntOrNull() }
        val pb = b.trim().removePrefix("v").substringBefore('-').split('.').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    // ---- manifest ----

    private fun normalizeSha(s: String): String =
        s.trim().lowercase().removePrefix("sha256:").removePrefix("sha256=")

    fun parseManifest(body: String): Info {
        val o = JSONObject(body)
        if (o.has("versionCode") || o.has("version_code")) {
            val name = o.optString("versionName", o.optString("version", ""))
            val code = o.optLong("versionCode", o.optLong("version_code", versionCodeOf(name)))
            return Info(
                versionName = name.ifBlank { "?" },
                versionCode = code,
                url = o.optString("url", o.optString("apk", "")),
                sha256 = normalizeSha(o.optString("sha256", "")),
                notes = o.optString("notes", o.optString("changelog", "")),
                size = o.optLong("size", 0L)
            )
        }
        if (o.has("tag_name")) {
            val name = o.optString("tag_name").removePrefix("v")
            var url = ""
            var sha = ""
            var size = 0L
            val assets = o.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val n = a.optString("name")
                    if (n.endsWith(".apk", ignoreCase = true)) {
                        url = a.optString("browser_download_url", "")
                        sha = normalizeSha(a.optString("digest", ""))
                        size = a.optLong("size", 0L)
                        break
                    }
                }
            }
            return Info(name, versionCodeOf(name), url, sha, o.optString("body", ""), size)
        }
        throw IllegalArgumentException("无法识别的更新清单格式")
    }

    private fun fetchText(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Tsubasa-Android/" + com.tsubasa.mobile.BuildConfig.VERSION_NAME)
        conn.setRequestProperty("Accept", "application/json, text/plain, */*")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** Blocking check; call from a worker thread or through checkAsync. */
    fun check(url: String): Info = parseManifest(fetchText(url))

    fun checkAsync(url: String, cb: (Info?, String?) -> Unit) {
        io.execute {
            try {
                val info = check(url)
                main.post { cb(info, null) }
            } catch (e: Exception) {
                main.post { cb(null, e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    // ---- download + install ----

    interface InstallListener {
        fun onProgress(percent: Int)
        fun onStatus(text: String)
        fun onFinished(ok: Boolean, message: String)
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun canInstallPackages(ctx: Context): Boolean =
        ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(ctx: Context) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    fun downloadAndInstall(ctx: Context, info: Info, listener: InstallListener) {
        val appCtx = ctx.applicationContext
        io.execute {
            val apk = File(appCtx.cacheDir, "update-${info.versionName}.apk")
            try {
                if (info.url.isBlank()) throw IllegalStateException("清单里没有 APK 下载地址")
                main.post { listener.onStatus("正在下载 ${info.versionName}…") }
                val conn = URL(info.url).openConnection() as HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "Tsubasa-Android/" + com.tsubasa.mobile.BuildConfig.VERSION_NAME)
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IllegalStateException("下载失败：HTTP $code")
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.size
                    var done = 0L
                    var lastPct = -1
                    conn.inputStream.use { ins ->
                        apk.outputStream().use { out ->
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                val n = ins.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        main.post { listener.onProgress(pct) }
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }

                if (apk.length() <= 0) throw IllegalStateException("下载的 APK 为空")
                if (info.sha256.isNotBlank()) {
                    main.post { listener.onStatus("正在校验 SHA-256…") }
                    val got = sha256(apk)
                    if (!got.equals(info.sha256, ignoreCase = true)) {
                        apk.delete()
                        throw IllegalStateException("SHA-256 校验失败（文件可能损坏或被篡改）")
                    }
                }
                if (!canInstallPackages(appCtx)) {
                    main.post {
                        listener.onStatus("需要“安装未知应用”权限")
                        openInstallPermissionSettings(appCtx)
                        listener.onFinished(false, "请在系统设置中允许本应用安装未知应用，然后再次点击“下载并安装”")
                    }
                    return@execute
                }
                main.post { listener.onStatus("正在安装…") }
                installApk(appCtx, apk, listener)
            } catch (e: Exception) {
                main.post { listener.onFinished(false, e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private fun installApk(ctx: Context, apk: File, listener: InstallListener) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setSize(apk.length())
        val sessionId = pi.createSession(params)
        val session = pi.openSession(sessionId)
        try {
            session.openWrite("tsubasa.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
        } catch (e: Exception) {
            session.abandon()
            session.close()
            throw e
        }

        val action = "com.tsubasa.mobile.INSTALL_RESULT"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val status = intent?.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE) ?: PackageInstaller.STATUS_FAILURE
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirm: Intent? = intent?.getParcelableExtra(Intent.EXTRA_INTENT)
                        if (confirm != null) {
                            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            try {
                                ctx.startActivity(confirm)
                            } catch (e: Exception) {
                                listener.onFinished(false, "无法打开安装确认界面")
                            }
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        try {
                            ctx.unregisterReceiver(this)
                        } catch (_: Exception) {
                        }
                        listener.onProgress(100)
                        listener.onFinished(true, "安装完成，请重新打开应用")
                    }
                    else -> {
                        try {
                            ctx.unregisterReceiver(this)
                        } catch (_: Exception) {
                        }
                        val msg = intent?.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                        listener.onFinished(false, "安装失败（状态 $status）$msg")
                    }
                }
            }
        }
        val filter = IntentFilter(action)
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ctx.registerReceiver(receiver, filter)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pending = PendingIntent.getBroadcast(
            ctx, sessionId,
            Intent(action).setPackage(ctx.packageName),
            flags
        )
        session.commit(pending.intentSender)
        session.close()
    }
}
