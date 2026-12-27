package com.tsubasa.mobile

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.tsubasa.engine.Engine
import com.tsubasa.mobile.widget.PulseDotView
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var dot: PulseDotView
    private lateinit var tvState: TextView
    private lateinit var tvServer: TextView
    private lateinit var tvRtt: TextView
    private lateinit var tvBw: TextView
    private lateinit var tvLoss: TextView
    private lateinit var tvUptime: TextView
    private lateinit var tvTraffic: TextView
    private lateinit var tvFec: TextView
    private lateinit var tvError: TextView
    private lateinit var tvVersion: TextView
    private lateinit var btnConnect: Button

    private val handler = Handler(Looper.getMainLooper())
    private var ticking = false

    private val tick = object : Runnable {
        override fun run() {
            refreshStatus()
            if (ticking) handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        dot = findViewById(R.id.dot)
        tvState = findViewById(R.id.tvState)
        tvServer = findViewById(R.id.tvServer)
        tvRtt = findViewById(R.id.tvRtt)
        tvBw = findViewById(R.id.tvBw)
        tvLoss = findViewById(R.id.tvLoss)
        tvUptime = findViewById(R.id.tvUptime)
        tvTraffic = findViewById(R.id.tvTraffic)
        tvFec = findViewById(R.id.tvFec)
        tvError = findViewById(R.id.tvError)
        tvVersion = findViewById(R.id.tvVersion)
        btnConnect = findViewById(R.id.btnConnect)

        btnConnect.setOnClickListener { onConnectClicked() }
        findViewById<Button>(R.id.btnConfig).setOnClickListener {
            startActivity(Intent(this, ConfigActivity::class.java))
        }
        findViewById<Button>(R.id.btnLogs).setOnClickListener {
            startActivity(Intent(this, LogsActivity::class.java))
        }
        findViewById<Button>(R.id.btnUpdate).setOnClickListener {
            startActivity(Intent(this, UpdateActivity::class.java))
        }

        tvVersion.text = "应用 ${appVersionName()} · 引擎 ${Engine.version()} · 协议 312 代"
        btnConnect.requestFocus()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 101)
        }
    }

    override fun onResume() {
        super.onResume()
        ticking = true
        handler.removeCallbacks(tick)
        handler.post(tick)
        maybeAutoCheckUpdate()
    }

    override fun onPause() {
        ticking = false
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun appVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private fun onConnectClicked() {
        val st = try {
            JSONObject(Engine.status())
        } catch (e: Exception) {
            JSONObject()
        }
        val state = st.optString("state", "stopped")
        if (TsubasaVpnService.active || state == "running" || state == "starting") {
            TsubasaVpnService.stop(this)
            handler.postDelayed({ refreshStatus() }, 400)
            return
        }
        val cfg = ConfigStore.load(this)
        if (cfg.server.isBlank() || cfg.password.isEmpty()) {
            Toast.makeText(this, "请先在“配置”里填写服务器地址和密码", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, ConfigActivity::class.java))
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) {
            startActivityForResult(consent, REQ_VPN)
        } else {
            launchTunnel(cfg)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                launchTunnel(ConfigStore.load(this))
            } else {
                Toast.makeText(this, "未授予 VPN 权限，无法建立隧道", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun launchTunnel(cfg: TunnelConfig) {
        TsubasaVpnService.start(this, cfg.toJson().toString())
        btnConnect.postDelayed({ refreshStatus() }, 300)
    }

    private fun refreshStatus() {
        val st = try {
            JSONObject(Engine.status())
        } catch (e: Exception) {
            JSONObject()
        }
        var state = st.optString("state", "stopped")
        val err = st.optString("error", "")
        val active = TsubasaVpnService.active
        // The service is up but the engine has not been handed the fd yet.
        if (active && state == "stopped") state = "starting"

        val (label, color) = when (state) {
            "running" -> "已连接" to Color.parseColor("#4BE3A8")
            "starting" -> "正在连接…" to Color.parseColor("#FFD166")
            "failed" -> "连接失败" to Color.parseColor("#FF7B85")
            else -> "未连接" to Color.parseColor("#8C9AB0")
        }
        tvState.text = label
        tvState.setTextColor(if (state == "running") Color.parseColor("#F5F8FF") else color)
        dot.setState(color, state == "starting" || state == "running")

        val cfg = ConfigStore.load(this)
        val server = st.optString("server", "").ifBlank { cfg.server }
        tvServer.text = if (server.isBlank()) "未配置服务器 — 点击“配置”填写" else "服务器 $server"

        val stats = st.optJSONObject("stats")
        if (state == "running" && stats != null) {
            val rtt = stats.optDouble("rtt_ms", Double.NaN)
            val minRtt = stats.optDouble("min_rtt_ms", Double.NaN)
            val bw = stats.optDouble("btlbw_mbps", Double.NaN)
            val loss = stats.optDouble("loss_pct", Double.NaN)
            val secured = stats.optBoolean("secured", false)
            val down = stats.optLong("bytes_down", 0L)
            val up = stats.optLong("bytes_up", 0L)
            val delivered = stats.optLong("delivered", 0L)
            val recovered = stats.optLong("recovered", 0L)

            tvRtt.text = if (rtt.isNaN() || rtt <= 0) "—" else "${rtt.toInt()} ms"
            tvBw.text = if (bw.isNaN() || bw <= 0) "—" else String.format(Locale.US, "%.1f Mbps", bw)
            tvLoss.text = if (loss.isNaN()) "—" else String.format(Locale.US, "%.2f %%", loss)
            tvUptime.text = formatDuration(st.optLong("uptime", 0))
            tvTraffic.text = "↓ ${humanBytes(down)}    ↑ ${humanBytes(up)}"
            val rttNote = if (!minRtt.isNaN() && minRtt > 0) "最低 ${minRtt.toInt()} ms · " else ""
            tvFec.text = "${rttNote}FEC 修复 $recovered / 交付 $delivered · " +
                    (if (secured) "后量子密钥已协商 ✓" else "密钥协商中…")
        } else if (state == "starting") {
            tvRtt.text = "—"
            tvBw.text = "—"
            tvLoss.text = "—"
            tvUptime.text = "—"
            tvTraffic.text = "↓ 0 B    ↑ 0 B"
            tvFec.text = "正在与服务器握手并校准路径…"
        } else {
            tvRtt.text = "—"
            tvBw.text = "—"
            tvLoss.text = "—"
            tvUptime.text = "—"
            tvTraffic.text = "↓ 0 B    ↑ 0 B"
            tvFec.text = "FEC 修复 0 / 交付 0"
        }

        if (err.isNotBlank() && (state == "failed" || state == "stopped")) {
            tvError.visibility = View.VISIBLE
            tvError.text = err
        } else {
            tvError.visibility = View.GONE
        }

        val up = state == "running" || state == "starting"
        btnConnect.text = if (up) getString(R.string.disconnect) else getString(R.string.connect)
        btnConnect.setBackgroundResource(if (up) R.drawable.bg_glass_danger else R.drawable.bg_glass_primary)
    }

    private fun formatDuration(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun humanBytes(n: Long): String {
        if (n < 1024) return "$n B"
        val kb = n / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun maybeAutoCheckUpdate() {
        if (!ConfigStore.autoUpdate(this)) return
        val now = System.currentTimeMillis()
        if (now - ConfigStore.lastCheck(this) < 6 * 3600_000L) return
        ConfigStore.setLastCheck(this, now)
        UpdateManager.checkAsync(ConfigStore.updateUrl(this)) { info, _ ->
            if (info != null && !isFinishing && UpdateManager.isNewer(this, info)) {
                showUpdateDialog(info)
            }
        }
    }

    private fun showUpdateDialog(info: UpdateManager.Info) {
        val notes = info.notes.trim().let { if (it.length > 900) it.take(900) + "…" else it }
        AlertDialog.Builder(this)
            .setTitle("发现新版本 v${info.versionName}")
            .setMessage(notes.ifBlank { "建议更新到最新版本。" })
            .setPositiveButton("去更新") { _, _ ->
                startActivity(Intent(this, UpdateActivity::class.java))
            }
            .setNegativeButton("稍后", null)
            .show()
    }

    companion object {
        private const val REQ_VPN = 100
    }
}
