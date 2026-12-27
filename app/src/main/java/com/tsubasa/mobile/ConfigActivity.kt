package com.tsubasa.mobile

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.Toast
import com.tsubasa.engine.Engine
import org.json.JSONArray
import org.json.JSONObject

class ConfigActivity : Activity() {

    private lateinit var etLink: EditText
    private lateinit var etServer: EditText
    private lateinit var etPassword: EditText
    private lateinit var etAlso: EditText
    private lateinit var etTunAddr: EditText
    private lateinit var etDns: EditText
    private lateinit var etRoutes: EditText
    private lateinit var etTunMtu: EditText
    private lateinit var etMtu: EditText
    private lateinit var swFec: Switch
    private lateinit var etFecGen: EditText
    private lateinit var etFecTarget: EditText
    private lateinit var swHarq: Switch
    private lateinit var etPaths: EditText
    private lateinit var etKeepalive: EditText
    private lateinit var swObfs: Switch
    private lateinit var spObfsPrefix: Spinner
    private lateinit var spLook: Spinner
    private lateinit var etLookName: EditText
    private lateinit var spHop: Spinner
    private lateinit var swCalibrate: Switch
    private lateinit var swPmtu: Switch
    private lateinit var swReorder: Switch
    private lateinit var swCC: Switch
    private lateinit var swBlockIPv6: Switch
    private lateinit var swVerbose: Switch
    private lateinit var etUpdateUrl: EditText
    private lateinit var swAutoUpdate: Switch

    private var loading = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_config)

        etLink = findViewById(R.id.etLink)
        etServer = findViewById(R.id.etServer)
        etPassword = findViewById(R.id.etPassword)
        etAlso = findViewById(R.id.etAlso)
        etTunAddr = findViewById(R.id.etTunAddr)
        etDns = findViewById(R.id.etDns)
        etRoutes = findViewById(R.id.etRoutes)
        etTunMtu = findViewById(R.id.etTunMtu)
        etMtu = findViewById(R.id.etMtu)
        swFec = findViewById(R.id.swFec)
        etFecGen = findViewById(R.id.etFecGen)
        etFecTarget = findViewById(R.id.etFecTarget)
        swHarq = findViewById(R.id.swHarq)
        etPaths = findViewById(R.id.etPaths)
        etKeepalive = findViewById(R.id.etKeepalive)
        swObfs = findViewById(R.id.swObfs)
        spObfsPrefix = findViewById(R.id.spObfsPrefix)
        spLook = findViewById(R.id.spLook)
        etLookName = findViewById(R.id.etLookName)
        spHop = findViewById(R.id.spHop)
        swCalibrate = findViewById(R.id.swCalibrate)
        swPmtu = findViewById(R.id.swPmtu)
        swReorder = findViewById(R.id.swReorder)
        swCC = findViewById(R.id.swCC)
        swBlockIPv6 = findViewById(R.id.swBlockIPv6)
        swVerbose = findViewById(R.id.swVerbose)
        etUpdateUrl = findViewById(R.id.etUpdateUrl)
        swAutoUpdate = findViewById(R.id.swAutoUpdate)

        setupSpinner(spObfsPrefix, R.array.obfs_prefix_entries)
        setupSpinner(spLook, R.array.look_entries)
        setupSpinner(spHop, R.array.hop_entries)

        spLook.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!loading && position == 1 && swObfs.isChecked) swObfs.isChecked = false
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        swObfs.setOnCheckedChangeListener { _, checked ->
            if (!loading && checked) {
                spLook.setSelection(0)
                etLookName.setText("")
            }
        }

        fill(ConfigStore.load(this))

        findViewById<Button>(R.id.btnImport).setOnClickListener { onImportClicked() }
        findViewById<Button>(R.id.btnSubscribe).setOnClickListener { onSubscribeClicked() }
        findViewById<Button>(R.id.btnCancel).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnSave).setOnClickListener { onSaveClicked() }

        etServer.requestFocus()
    }

    private fun setupSpinner(sp: Spinner, arrayRes: Int) {
        val adapter = ArrayAdapter.createFromResource(this, arrayRes, android.R.layout.simple_spinner_item)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sp.adapter = adapter
    }

    private fun fill(cfg: TunnelConfig) {
        loading = true
        etServer.setText(cfg.server)
        etPassword.setText(cfg.password)
        etAlso.setText(cfg.also)
        etTunAddr.setText(cfg.tunAddr)
        etDns.setText(cfg.dns)
        etRoutes.setText(cfg.routes)
        etTunMtu.setText(cfg.tunMtu.toString())
        etMtu.setText(cfg.mtu.toString())
        swFec.isChecked = cfg.fec
        etFecGen.setText(cfg.fecGen.toString())
        etFecTarget.setText(cfg.fecTarget.toString())
        swHarq.isChecked = cfg.harq
        etPaths.setText(cfg.paths.toString())
        etKeepalive.setText(cfg.keepalive.toString())
        swObfs.isChecked = cfg.obfs
        spObfsPrefix.setSelection(if (cfg.obfsPrefix == "tls") 1 else 0)
        spLook.setSelection(if (cfg.look == "quic") 1 else 0)
        etLookName.setText(cfg.lookName)
        spHop.setSelection(
            when (cfg.hop) {
                "0" -> 1
                "15m" -> 2
                "30m" -> 3
                "60m", "1h" -> 4
                else -> 0
            }
        )
        swCalibrate.isChecked = cfg.calibrate
        swPmtu.isChecked = cfg.pmtu
        swReorder.isChecked = cfg.reorder
        swCC.isChecked = cfg.cc
        swBlockIPv6.isChecked = cfg.blockIPv6
        swVerbose.isChecked = cfg.verbose
        etUpdateUrl.setText(ConfigStore.updateUrl(this))
        swAutoUpdate.isChecked = ConfigStore.autoUpdate(this)
        // Spinner callbacks fire asynchronously after setSelection; release the guard then.
        spLook.post { loading = false }
    }

    private fun intOf(et: EditText, def: Int): Int = et.text.toString().trim().toIntOrNull() ?: def

    private fun onSaveClicked() {
        val cfg = TunnelConfig()
        cfg.server = etServer.text.toString().trim()
        cfg.password = etPassword.text.toString()
        cfg.also = etAlso.text.toString().trim()
        cfg.tunAddr = etTunAddr.text.toString().trim().ifEmpty { "10.9.0.2/24" }
        cfg.dns = etDns.text.toString().trim().ifEmpty { "1.1.1.1, 8.8.8.8" }
        cfg.routes = etRoutes.text.toString().trim().ifEmpty { "0.0.0.0/0" }
        cfg.tunMtu = intOf(etTunMtu, 1380).coerceIn(576, 9000)
        cfg.mtu = intOf(etMtu, 1452).coerceIn(576, 65507)
        cfg.fec = swFec.isChecked
        cfg.fecGen = intOf(etFecGen, 16).coerceIn(1, 64)
        cfg.fecTarget = etFecTarget.text.toString().trim().toDoubleOrNull() ?: 0.001
        cfg.harq = swHarq.isChecked
        cfg.paths = intOf(etPaths, 4).coerceIn(1, 8)
        cfg.keepalive = intOf(etKeepalive, 15).coerceIn(0, 3600)
        cfg.obfs = swObfs.isChecked
        cfg.obfsPrefix = if (spObfsPrefix.selectedItemPosition == 1) "tls" else "none"
        cfg.look = if (spLook.selectedItemPosition == 1) "quic" else ""
        cfg.lookName = etLookName.text.toString().trim()
        cfg.hop = when (spHop.selectedItemPosition) {
            1 -> "0"
            2 -> "15m"
            3 -> "30m"
            4 -> "60m"
            else -> ""
        }
        cfg.calibrate = swCalibrate.isChecked
        cfg.pmtu = swPmtu.isChecked
        cfg.reorder = swReorder.isChecked
        cfg.cc = swCC.isChecked
        cfg.blockIPv6 = swBlockIPv6.isChecked
        cfg.verbose = swVerbose.isChecked

        // obfs and look are mutually exclusive in the protocol.
        if (cfg.look == "quic") cfg.obfs = false else cfg.lookName = ""

        if (cfg.server.isNotBlank()) {
            for (s in cfg.server.split(',')) {
                val t = s.trim()
                if (t.isNotEmpty() && !t.contains(':')) {
                    toast("服务器地址要带端口，例如 example.com:15300")
                    return
                }
            }
        }
        if (cfg.look == "quic" && cfg.lookName.isBlank()) {
            toast("使用 quic 外观时必须填写伪装的网站域名（look-name）")
            return
        }
        if (cfg.tunAddresses().isEmpty()) {
            toast("隧道内地址格式不对，应类似 10.9.0.2/24")
            return
        }
        if (cfg.fecTarget <= 0.0 || cfg.fecTarget >= 1.0) {
            toast("残余丢包目标需在 0 到 1 之间，例如 0.001")
            return
        }

        ConfigStore.save(this, cfg)
        val url = etUpdateUrl.text.toString().trim()
        ConfigStore.setUpdateUrl(this, url)
        ConfigStore.setAutoUpdate(this, swAutoUpdate.isChecked)
        toast("已保存")
        finish()
    }

    private fun onImportClicked() {
        val text = etLink.text.toString().trim()
        if (text.isEmpty()) {
            toast("请先粘贴 tsubasa:// 链接")
            return
        }
        if (!text.startsWith("tsubasa://", ignoreCase = true)) {
            toast("这不是 tsubasa:// 链接；订阅地址请点“导入订阅”")
            return
        }
        try {
            val node = JSONObject(Engine.parseLink(text))
            applyNode(node)
            toast("已导入链接")
        } catch (e: Exception) {
            toast("链接解析失败：${e.message}")
        }
    }

    private fun onSubscribeClicked() {
        val text = etLink.text.toString().trim()
        if (!text.startsWith("http://", true) && !text.startsWith("https://", true)) {
            toast("请先粘贴订阅地址（http:// 或 https://）")
            return
        }
        toast("正在获取订阅…")
        Thread {
            try {
                val arr = JSONArray(Engine.fetchSubscription(text))
                runOnUiThread {
                    when {
                        arr.length() == 0 -> toast("订阅里没有节点")
                        arr.length() == 1 -> {
                            applyNode(arr.getJSONObject(0))
                            toast("已导入 1 个节点")
                        }
                        else -> {
                            val names = Array(arr.length()) { i ->
                                val o = arr.getJSONObject(i)
                                (o.optString("name", "节点 ${i + 1}") + "  ·  " + o.optString("server"))
                            }
                            AlertDialog.Builder(this)
                                .setTitle("选择节点")
                                .setItems(names) { _, which ->
                                    applyNode(arr.getJSONObject(which))
                                    toast("已导入节点")
                                }
                                .show()
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { toast("获取订阅失败：${e.message}") }
            }
        }.start()
    }

    private fun applyNode(o: JSONObject) {
        loading = true
        etServer.setText(o.optString("server", ""))
        etPassword.setText(o.optString("password", ""))
        etAlso.setText(o.optString("also", ""))
        val ip = o.optString("ip", "")
        if (ip.isNotBlank()) etTunAddr.setText(ip)

        val transport = o.optString("transport", "udp")
        val look = o.optString("look", "")
        val obfs = o.optBoolean("obfs", false)
        val prefix = o.optString("obfs_prefix", "none")
        val sni = o.optString("sni", "")

        if (transport != "udp") {
            toast("提示：该节点使用 $transport 传输；安卓端无需 root，仅支持 UDP，已按 UDP 导入")
        }
        when {
            look == "quic" -> {
                swObfs.isChecked = false
                spObfsPrefix.setSelection(0)
                spLook.setSelection(1)
                etLookName.setText(sni)
            }
            look == "tls" -> {
                swObfs.isChecked = false
                spLook.setSelection(0)
                etLookName.setText("")
                toast("提示：look=tls 只适用于 fake-TCP，安卓端已忽略该外观")
            }
            obfs -> {
                spLook.setSelection(0)
                etLookName.setText("")
                swObfs.isChecked = true
                spObfsPrefix.setSelection(if (prefix == "tls") 1 else 0)
            }
            else -> {
                swObfs.isChecked = false
                spLook.setSelection(0)
                etLookName.setText("")
                spObfsPrefix.setSelection(0)
            }
        }
        spLook.post { loading = false }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
