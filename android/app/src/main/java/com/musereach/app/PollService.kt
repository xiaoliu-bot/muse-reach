package com.musereach.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** 前台服务：长轮询中继取指令，执行后回传。通知栏一键停止。 */
class PollService : Service() {

    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.enabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, buildNotification())
        if (!running) {
            running = true
            thread(name = "reach-poll", isDaemon = true) { loop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun loop() {
        while (running) {
            try {
                if (!Prefs.enabled || Prefs.relayUrl.isEmpty() || Prefs.token.isEmpty()) {
                    Thread.sleep(2000); continue
                }
                val info = JSONObject()
                    .put("model", Build.MODEL)
                    .put("android", Build.VERSION.RELEASE)
                    .put("enabled", Prefs.enabled)
                    .put("accessibility", ReachAccessibilityService.instance != null)
                val resp = post("/v1/devices/${Prefs.deviceId}/poll",
                    JSONObject().put("wait_ms", 20000).put("info", info))
                val cmd = resp?.optJSONObject("command") ?: continue
                handle(cmd)
            } catch (_: Exception) {
                Thread.sleep(3000) // 断网退避
            }
        }
    }

    private fun handle(cmd: JSONObject) {
        val id = cmd.getString("command_id")
        val type = cmd.getString("type")
        val result = JSONObject().put("command_id", id).put("type", type)
        try {
            if (!Prefs.enabled) throw IllegalStateException("操控开关已关")
            val svc = ReachAccessibilityService.instance
                ?: throw IllegalStateException("无障碍服务未开启")
            val data = svc.execute(type, cmd.optJSONObject("params") ?: JSONObject())
            result.put("ok", true).put("data", data)
        } catch (e: Exception) {
            result.put("ok", false).put("error", e.message ?: e.toString())
        }
        try {
            post("/v1/devices/${Prefs.deviceId}/result", result)
        } catch (_: Exception) { }
    }

    private fun post(path: String, body: JSONObject): JSONObject? {
        val conn = URL(Prefs.relayUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10000
        conn.readTimeout = 30000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("X-Reach-Token", Prefs.token)
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val text = (if (conn.responseCode in 200..299) conn.inputStream
                    else conn.errorStream)?.bufferedReader()?.readText()
        conn.disconnect()
        return text?.let { JSONObject(it) }
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reach操控", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, PollService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Reach待命中")
            .setContentText("Muse 可操作此手机，点「停止」立即掐断")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "停止", stop).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.musereach.app.STOP"
        private const val CHANNEL = "reach"
        private const val NOTIF_ID = 42
    }
}
