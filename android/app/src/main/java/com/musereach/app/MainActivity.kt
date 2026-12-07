package com.musereach.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var relayInput: EditText
    private lateinit var tokenInput: EditText
    private lateinit var deviceInput: EditText
    private lateinit var toggleBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun label(text: String, size: Float = 15f) = TextView(this).apply {
            this.text = text; textSize = size
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        fun input(hint: String, value: String) = EditText(this).apply {
            this.hint = hint; setText(value); textSize = 15f
        }
        fun button(text: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text; setOnClickListener { onClick() }
        }

        root.addView(label("Reach · Muse Reach", 24f))
        root.addView(label("让你的 Muse 直接操作这台手机：看屏、点击、输入。\n" +
            "付款、密码、验证码等敏感操作会停下来交还给你。"))
        status = label("")
        root.addView(status)

        root.addView(label("中继地址（如 http://1.2.3.4:18793）"))
        relayInput = input("http://…:18793", Prefs.relayUrl); root.addView(relayInput)
        root.addView(label("Token（与中继一致，按密码保管）"))
        tokenInput = input("长随机串", Prefs.token); root.addView(tokenInput)
        root.addView(label("设备名"))
        deviceInput = input("设备名", Prefs.deviceId); root.addView(deviceInput)

        root.addView(button("保存配置") {
            Prefs.relayUrl = relayInput.text.toString()
            Prefs.token = tokenInput.text.toString()
            Prefs.deviceId = deviceInput.text.toString()
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            refresh()
        })
        root.addView(button("① 开启无障碍服务「Reach操控」") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        toggleBtn = button("") {
            Prefs.relayUrl = relayInput.text.toString()
            Prefs.token = tokenInput.text.toString()
            Prefs.deviceId = deviceInput.text.toString()
            Prefs.enabled = !Prefs.enabled
            if (Prefs.enabled) {
                startForegroundService(Intent(this, PollService::class.java))
            } else {
                stopService(Intent(this, PollService::class.java))
            }
            refresh()
        }
        root.addView(toggleBtn)
        root.addView(label("\n国产 ROM 提醒：请在系统设置里允许「Reach」自启动、" +
            "后台运行、关闭电池优化，否则息屏后会被杀。"))
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val a11y = ReachAccessibilityService.instance != null
        status.text = "\n无障碍：${if (a11y) "已开启 ✅" else "未开启 ❌"}" +
            "\n操控开关：${if (Prefs.enabled) "开（Muse 可操作）" else "关"}" +
            "\n设备名：${Prefs.deviceId}\n"
        toggleBtn.text = if (Prefs.enabled) "② 停止操控" else "② 启动操控"
    }
}
