package com.musereach.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ReachAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: ReachAccessibilityService? = null
        private val SENSITIVE = listOf(
            "支付密码", "输入密码", "验证码", "指纹", "人脸识别", "面容",
            "提交订单", "确认支付", "转账", "立即支付", "确认付款",
            "确认付款", "立即付款", "免密支付"
        )
    }

    private var lastNodes: List<AccessibilityNodeInfo> = emptyList()

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    /** 在轮询线程同步执行一条指令，返回 data；失败抛异常带原因。 */
    fun execute(type: String, params: JSONObject): JSONObject = when (type) {
        "observe" -> observe()
        "tap" -> tapNorm(params.getInt("x"), params.getInt("y"))
        "tap_node" -> tapNode(params.getInt("node_id"))
        "swipe" -> swipe(params)
        "type" -> typeText(params.getString("text"), params.optBoolean("submit"))
        "key" -> key(params.getString("key"))
        "open_app" -> openApp(params.getString("app"))
        "wait" -> { Thread.sleep(params.optLong("ms", 1000).coerceIn(0, 15000))
                    JSONObject().put("waited", true) }
        else -> throw IllegalArgumentException("unknown command: $type")
    }

    // ---------- observe ----------

    private fun observe(): JSONObject {
        val root = rootInActiveWindow
            ?: throw IllegalStateException("no active window")
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collect(root, nodes, 0)
        lastNodes = nodes
        val arr = JSONArray()
        val texts = StringBuilder()
        nodes.forEachIndexed { i, n ->
            val r = Rect(); n.getBoundsInScreen(r)
            val text = n.text?.toString() ?: ""
            val desc = n.contentDescription?.toString() ?: ""
            texts.append(text).append(desc)
            arr.put(JSONObject()
                .put("id", i)
                .put("text", text)
                .put("desc", desc)
                .put("class", n.className?.toString()?.substringAfterLast('.') ?: "")
                .put("bounds", JSONArray(listOf(r.left, r.top, r.right, r.bottom)))
                .put("clickable", n.isClickable)
                .put("editable", n.isEditable)
                .put("scrollable", n.isScrollable)
                .put("password", n.isPassword))
        }
        val dm = resources.displayMetrics
        val out = JSONObject()
            .put("package", root.packageName?.toString() ?: "")
            .put("width", dm.widthPixels)
            .put("height", dm.heightPixels)
            .put("nodes", arr)
        SENSITIVE.firstOrNull { texts.contains(it) }?.let { out.put("sensitive", it) }
        screenshotB64()?.let { out.put("screenshot_b64", it) }
        return out
    }

    private fun collect(node: AccessibilityNodeInfo,
                        out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (out.size >= 400 || depth > 40) return
        val r = Rect(); node.getBoundsInScreen(r)
        val hasText = !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()
        if (hasText || node.isClickable || node.isEditable || node.isScrollable) {
            if (r.width() > 0 && r.height() > 0) out.add(node)
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collect(it, out, depth + 1) }
        }
    }

    private fun screenshotB64(): String? {
        val latch = CountDownLatch(1)
        var result: String? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(shot: ScreenshotResult) {
                    try {
                        val bmp = Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)
                        if (bmp != null) {
                            val soft = bmp.copy(Bitmap.Config.ARGB_8888, false)
                            val scaled = if (soft.width > 1080) {
                                val h = soft.height * 1080 / soft.width
                                Bitmap.createScaledBitmap(soft, 1080, h, true)
                            } else soft
                            val bos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 70, bos)
                            result = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                        }
                    } catch (_: Exception) {
                    } finally {
                        shot.hardwareBuffer.close()
                        latch.countDown()
                    }
                }
                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
        latch.await(5, TimeUnit.SECONDS)
        return result
    }

    // ---------- actions ----------

    private fun gesture(path: Path, durationMs: Long): JSONObject {
        val latch = CountDownLatch(1)
        var ok = false
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }, null)
        latch.await(5, TimeUnit.SECONDS)
        if (!ok) throw IllegalStateException("gesture cancelled")
        Thread.sleep(450) // 等页面反应，agent 随后 observe 验证
        return JSONObject().put("done", true)
    }

    private fun tapPx(x: Int, y: Int): JSONObject {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return gesture(path, 60)
    }

    private fun tapNorm(x1000: Int, y1000: Int): JSONObject {
        val dm = resources.displayMetrics
        return tapPx(dm.widthPixels * x1000 / 1000, dm.heightPixels * y1000 / 1000)
    }

    private fun tapNode(id: Int): JSONObject {
        val node = lastNodes.getOrNull(id)
            ?: throw IllegalStateException("node $id 不存在，先 observe")
        // 优先控件自身的点击动作，失败再点中心坐标
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Thread.sleep(450)
                return JSONObject().put("done", true).put("via", "action")
            }
            cur = cur.parent
        }
        val r = Rect(); node.getBoundsInScreen(r)
        return tapPx(r.centerX(), r.centerY()).put("via", "coords")
    }

    private fun swipe(p: JSONObject): JSONObject {
        val dm = resources.displayMetrics
        fun x(v: Int) = dm.widthPixels * v / 1000f
        fun y(v: Int) = dm.heightPixels * v / 1000f
        val path = Path().apply {
            moveTo(x(p.getInt("x1")), y(p.getInt("y1")))
            lineTo(x(p.getInt("x2")), y(p.getInt("y2")))
        }
        return gesture(path, p.optLong("duration_ms", 350))
    }

    private fun typeText(text: String, submit: Boolean): JSONObject {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: throw IllegalStateException("没有聚焦的输入框，先点输入框")
        if (focused.isPassword) throw IllegalStateException("密码框拒绝写入，交还用户")
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            throw IllegalStateException("写入失败")
        }
        if (submit) {
            focused.performAction(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        Thread.sleep(600)
        return JSONObject().put("done", true)
    }

    private fun key(k: String): JSONObject {
        val action = when (k) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            else -> throw IllegalArgumentException("unknown key $k")
        }
        if (!performGlobalAction(action)) throw IllegalStateException("key failed")
        Thread.sleep(450)
        return JSONObject().put("done", true)
    }

    private fun openApp(app: String): JSONObject {
        val pm = packageManager
        var pkg = app
        if (!app.contains('.')) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val match = pm.queryIntentActivities(intent, 0)
                .firstOrNull { it.loadLabel(pm).toString().contains(app) }
                ?: throw IllegalStateException("找不到应用「$app」")
            pkg = match.activityInfo.packageName
        }
        val launch = pm.getLaunchIntentForPackage(pkg)
            ?: throw IllegalStateException("应用 $pkg 无启动入口")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        Thread.sleep(1500)
        return JSONObject().put("done", true).put("package", pkg)
    }
}
