package com.tsubasa.mobile

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tsubasa.engine.Engine

class LogsActivity : Activity() {

    private lateinit var tvLogs: TextView
    private lateinit var scroll: ScrollView
    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private val poll = object : Runnable {
        override fun run() {
            val text = try {
                Engine.logs()
            } catch (e: Exception) {
                ""
            }
            if (text != tvLogs.text.toString()) {
                val atBottom = scroll.getChildAt(0) != null &&
                        scroll.scrollY + scroll.height >= scroll.getChildAt(0).height - 40
                tvLogs.text = text.ifBlank { "暂无日志。连接后这里会显示引擎输出。" }
                if (atBottom) scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
            }
            if (running) handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_logs)
        tvLogs = findViewById(R.id.tvLogs)
        scroll = findViewById(R.id.scrollLogs)

        findViewById<Button>(R.id.btnCopyLogs).setOnClickListener {
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("tsubasa-logs", tvLogs.text.toString()))
            Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnScrollBottom).setOnClickListener {
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    override fun onResume() {
        super.onResume()
        running = true
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    override fun onPause() {
        running = false
        handler.removeCallbacks(poll)
        super.onPause()
    }
}
