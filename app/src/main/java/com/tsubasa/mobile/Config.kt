package com.tsubasa.mobile

import android.content.Context
import org.json.JSONObject

/**
 * Everything needed to bring a tunnel up. Field names and defaults follow the
 * flags of tsubasa-tun 312.25; the extra fields at the bottom are Android's
 * VpnService.Builder settings and never leave the phone.
 */
data class TunnelConfig(
    var server: String = "",
    var password: String = "",
    var tunAddr: String = "10.9.0.2/24",
    var also: String = "",
    var tunMtu: Int = 1380,
    var mtu: Int = 1452,
    var window: String = "auto",
    var fec: Boolean = true,
    var fecGen: Int = 16,
    var fecMin: Int = 0,
    var fecTarget: Double = 0.001,
    var harq: Boolean = true,
    var obfs: Boolean = false,
    var obfsPrefix: String = "none",
    var look: String = "",
    var lookName: String = "",
    var paths: Int = 4,
    var calibrate: Boolean = true,
    var pmtu: Boolean = true,
    var reorder: Boolean = true,
    var keepalive: Int = 15,
    var hop: String = "",
    var cc: Boolean = false,
    var blockIPv6: Boolean = false,
    var verbose: Boolean = false,
    // Android VpnService.Builder settings
    var dns: String = "1.1.1.1, 8.8.8.8",
    var routes: String = "0.0.0.0/0"
) {
    /** JSON handed to the Go engine's Start(). */
    fun toEngineJson(): String = JSONObject().apply {
        put("server", server.trim())
        put("password", password)
        put("tunAddr", tunAddr.trim())
        put("also", also.trim())
        put("tunMtu", tunMtu)
        put("mtu", mtu)
        put("window", window.trim())
        put("fec", fec)
        put("fecGen", fecGen)
        put("fecMin", fecMin)
        put("fecTarget", fecTarget)
        put("harq", harq)
        put("obfs", obfs)
        put("obfsPrefix", obfsPrefix)
        put("look", look)
        put("lookName", lookName.trim())
        put("paths", paths)
        put("calibrate", calibrate)
        put("pmtu", pmtu)
        put("reorder", reorder)
        put("keepalive", keepalive)
        put("hop", hop)
        put("cc", cc)
        put("blockIPv6", blockIPv6)
        put("verbose", verbose)
    }.toString()

    fun toJson(): JSONObject = JSONObject().apply {
        put("server", server)
        put("password", password)
        put("tunAddr", tunAddr)
        put("also", also)
        put("tunMtu", tunMtu)
        put("mtu", mtu)
        put("window", window)
        put("fec", fec)
        put("fecGen", fecGen)
        put("fecMin", fecMin)
        put("fecTarget", fecTarget)
        put("harq", harq)
        put("obfs", obfs)
        put("obfsPrefix", obfsPrefix)
        put("look", look)
        put("lookName", lookName)
        put("paths", paths)
        put("calibrate", calibrate)
        put("pmtu", pmtu)
        put("reorder", reorder)
        put("keepalive", keepalive)
        put("hop", hop)
        put("cc", cc)
        put("blockIPv6", blockIPv6)
        put("verbose", verbose)
        put("dns", dns)
        put("routes", routes)
    }

    /** The addresses the VPN interface will carry: (ip, prefixLength) pairs. */
    fun tunAddresses(): List<Pair<String, Int>> =
        tunAddr.split(",").mapNotNull { part ->
            val s = part.trim()
            if (s.isEmpty()) return@mapNotNull null
            val slash = s.indexOf('/')
            if (slash <= 0) return@mapNotNull null
            val len = s.substring(slash + 1).toIntOrNull() ?: return@mapNotNull null
            s.substring(0, slash) to len
        }

    companion object {
        fun fromJson(o: JSONObject): TunnelConfig {
            val d = TunnelConfig()
            return TunnelConfig(
                server = o.optString("server", d.server),
                password = o.optString("password", d.password),
                tunAddr = o.optString("tunAddr", d.tunAddr),
                also = o.optString("also", d.also),
                tunMtu = o.optInt("tunMtu", d.tunMtu),
                mtu = o.optInt("mtu", d.mtu),
                window = o.optString("window", d.window),
                fec = o.optBoolean("fec", d.fec),
                fecGen = o.optInt("fecGen", d.fecGen),
                fecMin = o.optInt("fecMin", d.fecMin),
                fecTarget = o.optDouble("fecTarget", d.fecTarget),
                harq = o.optBoolean("harq", d.harq),
                obfs = o.optBoolean("obfs", d.obfs),
                obfsPrefix = o.optString("obfsPrefix", d.obfsPrefix),
                look = o.optString("look", d.look),
                lookName = o.optString("lookName", d.lookName),
                paths = o.optInt("paths", d.paths),
                calibrate = o.optBoolean("calibrate", d.calibrate),
                pmtu = o.optBoolean("pmtu", d.pmtu),
                reorder = o.optBoolean("reorder", d.reorder),
                keepalive = o.optInt("keepalive", d.keepalive),
                hop = o.optString("hop", d.hop),
                cc = o.optBoolean("cc", d.cc),
                blockIPv6 = o.optBoolean("blockIPv6", d.blockIPv6),
                verbose = o.optBoolean("verbose", d.verbose),
                dns = o.optString("dns", d.dns),
                routes = o.optString("routes", d.routes)
            )
        }
    }
}

object ConfigStore {
    private const val PREFS = "tsubasa"
    private const val KEY_CONFIG = "config"
    private const val KEY_UPDATE_URL = "update_url"
    private const val KEY_AUTO_UPDATE = "auto_update"
    private const val KEY_LAST_CHECK = "last_check"

    /**
     * Default update manifest. Point it at your own release's update.json
     * (the bundled GitHub Actions workflow uploads one with every release),
     * or change it in 配置 → 软件更新.
     */
    const val DEFAULT_UPDATE_URL =
        "https://github.com/Bo-LuoChuixue/tsubasa-android/releases/latest/download/update.json"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): TunnelConfig {
        val raw = prefs(ctx).getString(KEY_CONFIG, null) ?: return TunnelConfig()
        return try {
            TunnelConfig.fromJson(JSONObject(raw))
        } catch (e: Exception) {
            TunnelConfig()
        }
    }

    fun save(ctx: Context, cfg: TunnelConfig) {
        prefs(ctx).edit().putString(KEY_CONFIG, cfg.toJson().toString()).apply()
    }

    fun updateUrl(ctx: Context): String =
        prefs(ctx).getString(KEY_UPDATE_URL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_UPDATE_URL

    fun setUpdateUrl(ctx: Context, url: String) {
        prefs(ctx).edit().putString(KEY_UPDATE_URL, url.trim()).apply()
    }

    fun autoUpdate(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_AUTO_UPDATE, true)

    fun setAutoUpdate(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_UPDATE, on).apply()
    }

    fun lastCheck(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_CHECK, 0L)

    fun setLastCheck(ctx: Context, at: Long) {
        prefs(ctx).edit().putLong(KEY_LAST_CHECK, at).apply()
    }
}
