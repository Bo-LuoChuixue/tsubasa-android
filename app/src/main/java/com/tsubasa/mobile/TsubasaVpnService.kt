package com.tsubasa.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.tsubasa.engine.Engine
import com.tsubasa.engine.Protector
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.util.Locale

/**
 * Owns the Android VPN interface. VpnService.Builder makes the TUN device and
 * installs addresses, routes and DNS; the file descriptor is handed to the Go
 * engine (the same relay/FEC/link code the desktop client runs). Every socket
 * the engine opens is protected through the Protector callback, so the wire
 * never loops back into the tunnel it carries.
 */
class TsubasaVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.tsubasa.mobile.action.START"
        const val ACTION_STOP = "com.tsubasa.mobile.action.STOP"
        const val EXTRA_CONFIG = "config"
        private const val CHANNEL_ID = "tunnel"
        private const val NOTIF_ID = 1001

        /** True from the moment START is received until the tunnel is torn down. */
        @Volatile
        var active: Boolean = false
            private set

        fun start(ctx: Context, configJson: String) {
            val i = Intent(ctx, TsubasaVpnService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_CONFIG, configJson)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) {
            val i = Intent(ctx, TsubasaVpnService::class.java).setAction(ACTION_STOP)
            ctx.startService(i)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tunFd: ParcelFileDescriptor? = null
    private var lastNotifText = ""

    private val poller = object : Runnable {
        override fun run() {
            if (!active) return
            val st = try {
                JSONObject(Engine.status())
            } catch (e: Exception) {
                JSONObject()
            }
            val state = st.optString("state", "stopped")
            when (state) {
                "running" -> {
                    val stats = st.optJSONObject("stats")
                    val detail = StringBuilder("已连接")
                    if (stats != null) {
                        val rtt = stats.optDouble("rtt_ms", Double.NaN)
                        if (!rtt.isNaN() && rtt > 0) detail.append(" · ").append(rtt.toInt()).append(" ms")
                        val down = stats.optLong("bytes_down", 0L)
                        val up = stats.optLong("bytes_up", 0L)
                        detail.append(" · ↓").append(humanBytes(down)).append(" ↑").append(humanBytes(up))
                    }
                    updateNotification("已连接", detail.toString())
                }
                "starting" -> updateNotification("正在连接…", "握手与路径校准中")
                "failed", "stopped" -> {
                    // The engine gave up (handshake failed, fd closed, ...).
                    val err = st.optString("error", "")
                    updateNotification("已断开", err)
                    handler.postDelayed({ if (active) shutdown() }, 1200)
                    return
                }
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdown()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                active = true
                val raw = intent.getStringExtra(EXTRA_CONFIG) ?: ConfigStore.load(this).toJson().toString()
                val cfg = try {
                    TunnelConfig.fromJson(JSONObject(raw))
                } catch (e: Exception) {
                    ConfigStore.load(this)
                }
                handler.removeCallbacks(poller)
                lastNotifText = ""
                startForegroundCompat(buildNotification("正在连接…", "准备 VPN 接口"))
                // Resolving the server, building the interface and starting the
                // Go engine all happen off the main thread: the first one does
                // DNS on the underlying network, before the VPN is up.
                Thread {
                    try {
                        establish(cfg)
                        handler.postDelayed(poller, 600)
                    } catch (e: Exception) {
                        active = false
                        handler.post {
                            updateNotification("连接失败", e.message ?: "未知错误")
                            try {
                                Engine.stop()
                            } catch (_: Exception) {
                            }
                            handler.postDelayed({ stopSelf() }, 1200)
                        }
                    }
                }.start()
                return START_NOT_STICKY
            }
        }
        stopSelf()
        return START_NOT_STICKY
    }

    private fun establish(cfg: TunnelConfig) {
        closeFd()
        val addrs = cfg.tunAddresses()
        if (addrs.isEmpty()) throw IllegalArgumentException("隧道内地址格式错误，应类似 10.9.0.2/24")

        val builder = Builder()
            .setSession("Tsubasa")
            .setMtu(if (cfg.tunMtu in 576..9000) cfg.tunMtu else 1380)
            .setBlocking(false)

        var hasV6 = false
        for ((ip, len) in addrs) {
            builder.addAddress(ip, len)
            if (ip.contains(':')) hasV6 = true
        }

        val rawRoutes = cfg.routes.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        val routes = if (rawRoutes.isEmpty()) listOf("0.0.0.0/0") else rawRoutes
        var v4Default = false
        var v6Route = false
        for (r in routes) {
            val ip = r.substringBefore('/')
            val len = r.substringAfter('/', "32").toIntOrNull() ?: 32
            if (ip.contains(':')) {
                builder.addRoute(ip, len)
                v6Route = true
            } else {
                builder.addRoute(ip, len)
                if (len == 0) v4Default = true
            }
        }
        // Full tunnel with an IPv6 tunnel address also routes IPv6 into the tunnel.
        if (v4Default && hasV6 && !v6Route) builder.addRoute("::", 0)

        for (d in cfg.dns.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }) {
            builder.addDnsServer(d)
        }

        // The VPN's own sockets must not ride inside the VPN.
        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {
        }

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.setConfigureIntent(open)

        val pfd = builder.establish()
            ?: throw IllegalStateException("系统拒绝建立 VPN 接口（请确认没有其他 VPN 正在运行，并已授予授权）")
        tunFd = pfd

        val protector = object : Protector {
            override fun protect(fd: Long): Boolean =
                this@TsubasaVpnService.protect(fd.toInt())
        }
        // Resolve hostnames now, on the underlying network; once the tunnel is
        // up the app's own DNS would have to go somewhere sensible too, and this
        // keeps startup independent of that.
        val engineCfg = cfg.copy(server = resolveServers(cfg.server))
        Engine.start(engineCfg.toEngineJson(), pfd.fd.toLong(), protector)
    }

    /** Replaces hostnames in host:port[,host:port] with resolved IP literals. */
    private fun resolveServers(server: String): String {
        return server.split(',').map { part ->
            val s = part.trim()
            if (s.isEmpty()) return@map s
            val idx = s.lastIndexOf(':')
            if (idx <= 0) return@map s
            val host = s.substring(0, idx).trim('[', ']')
            val port = s.substring(idx + 1)
            val literal = host.contains(':') || host.all { it.isDigit() || it == '.' }
            if (host.isEmpty() || literal || port.isEmpty()) return@map s
            try {
                val addrs = InetAddress.getAllByName(host)
                val pick = addrs.firstOrNull { it is Inet4Address } ?: addrs.firstOrNull()
                val h = pick?.hostAddress ?: return@map s
                if (h.contains(':')) "[$h]:$port" else "$h:$port"
            } catch (e: Exception) {
                s
            }
        }.joinToString(",")
    }

    override fun onRevoke() {
        shutdown()
        super.onRevoke()
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        active = false
        handler.removeCallbacks(poller)
        val fd = tunFd
        tunFd = null
        // Engine.stop() can wait a few seconds for the client's goroutines;
        // keep that off the main thread.
        Thread {
            try {
                Engine.stop()
            } catch (_: Exception) {
            }
            try {
                fd?.close()
            } catch (_: Exception) {
            }
            handler.post {
                try {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } catch (_: Exception) {
                }
                stopSelf()
            }
        }.start()
    }

    private fun closeFd() {
        try {
            tunFd?.close()
        } catch (_: Exception) {
        }
        tunFd = null
    }

    // ---- notification ----

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        ch.description = getString(R.string.notif_channel_desc)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TsubasaVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tsubasa · $title")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stat), "断开", stop
                ).build()
            )
        return b.build()
    }

    private fun startForegroundCompat(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (e: Exception) {
            // Some OEM builds refuse the type; the VPN still runs without it.
            try {
                startForeground(NOTIF_ID, n)
            } catch (_: Exception) {
            }
        }
    }

    private fun updateNotification(title: String, text: String) {
        val key = "$title|$text"
        if (key == lastNotifText) return
        lastNotifText = key
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIF_ID, buildNotification(title, text))
        } catch (_: Exception) {
        }
    }

    private fun humanBytes(n: Long): String {
        if (n < 1024) return "$n B"
        val kb = n / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
