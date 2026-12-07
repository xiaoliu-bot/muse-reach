package com.musereach.app

import android.content.Context
import android.os.Build

object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("reach", Context.MODE_PRIVATE)

    var relayUrl: String
        get() = sp(App.ctx).getString("relay", "") ?: ""
        set(v) = sp(App.ctx).edit().putString("relay", v.trim().trimEnd('/')).apply()

    var token: String
        get() = sp(App.ctx).getString("token", "") ?: ""
        set(v) = sp(App.ctx).edit().putString("token", v.trim()).apply()

    var deviceId: String
        get() = sp(App.ctx).getString("device", null)
            ?: (Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "-")).also {
                sp(App.ctx).edit().putString("device", it).apply()
            }
        set(v) = sp(App.ctx).edit().putString("device", v.trim()).apply()

    /** 用户总开关，默认关。关掉后 agent 无法远程打开。 */
    var enabled: Boolean
        get() = sp(App.ctx).getBoolean("enabled", false)
        set(v) = sp(App.ctx).edit().putBoolean("enabled", v).apply()
}

/** 极简 Application 持有 context，避免各处传参。 */
class App : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        ctx = this
    }
    companion object { lateinit var ctx: Context }
}
