package com.tsubasa.mobile

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import com.tsubasa.engine.Engine
import java.util.Locale

class UpdateActivity : Activity() {

    private lateinit var tvCurrent: TextView
    private lateinit var tvLatest: TextView
    private lateinit var tvNotes: TextView
    private lateinit var tvStatus: TextView
    private lateinit var progress: ProgressBar
    private lateinit var btnCheck: Button
    private lateinit var btnInstall: Button

    private var info: UpdateManager.Info? = null
    private var installing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_update)

        tvCurrent = findViewById(R.id.tvCurrent)
        tvLatest = findViewById(R.id.tvLatest)
        tvNotes = findViewById(R.id.tvNotes)
        tvStatus = findViewById(R.id.tvStatus)
        progress = findViewById(R.id.progress)
        btnCheck = findViewById(R.id.btnCheck)
        btnInstall = findViewById(R.id.btnInstall)

        tvCurrent.text = "当前版本  v${UpdateManager.currentVersionName(this)}（${UpdateManager.currentVersionCode(this)}）\n引擎 ${Engine.version()} · ${Engine.versionLine()}"
        tvNotes.visibility = View.GONE

        btnCheck.setOnClickListener { check() }
        btnInstall.setOnClickListener { install() }

        check()
    }

    private fun check() {
        if (installing) return
        btnCheck.isEnabled = false
        btnInstall.isEnabled = false
        tvStatus.text = "正在检查更新…"
        UpdateManager.checkAsync(ConfigStore.updateUrl(this)) { found, err ->
            btnCheck.isEnabled = true
            if (found == null) {
                tvStatus.text = "检查失败：${err ?: "未知错误"}"
                return@checkAsync
            }
            info = found
            tvLatest.text = "最新版本  v${found.versionName}"
            tvNotes.visibility = View.VISIBLE
            tvNotes.text = found.notes.trim().ifBlank { "（该版本没有更新说明）" }
            if (UpdateManager.isNewer(this, found)) {
                val sizeText = if (found.size > 0) "，约 ${String.format(Locale.US, "%.1f", found.size / 1048576.0)} MB" else ""
                tvStatus.text = "发现新版本，可下载安装$sizeText"
                btnInstall.isEnabled = true
                btnInstall.requestFocus()
            } else {
                tvStatus.text = "已是最新版本"
                btnInstall.isEnabled = false
            }
        }
    }

    private fun install() {
        val target = info ?: return
        if (installing) return
        installing = true
        btnInstall.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        tvStatus.text = "准备下载…"
        UpdateManager.downloadAndInstall(this, target, object : UpdateManager.InstallListener {
            override fun onProgress(percent: Int) {
                progress.progress = percent
                tvStatus.text = "正在下载… $percent%"
            }

            override fun onStatus(text: String) {
                tvStatus.text = text
            }

            override fun onFinished(ok: Boolean, message: String) {
                installing = false
                tvStatus.text = message
                if (ok) {
                    progress.progress = 100
                } else {
                    btnInstall.isEnabled = true
                }
            }
        })
    }
}
