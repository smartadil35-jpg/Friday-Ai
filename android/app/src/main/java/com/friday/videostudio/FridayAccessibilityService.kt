package com.friday.videostudio

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * User-enabled accessibility bridge for FRIDAY's explicit phone-navigation commands.
 * It does not read or transmit screen contents; it only performs Home/Back/Recents and
 * dismisses the named app's task card from Recents after a spoken close command.
 */
class FridayAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun dismissTaskCard(appLabel: String, callback: (Boolean) -> Unit) {
        if (!performGlobalAction(GLOBAL_ACTION_RECENTS)) {
            callback(false)
            return
        }
        mainHandler.postDelayed({
            val root = rootInActiveWindow
            if (root == null) {
                callback(false)
                return@postDelayed
            }
            val matches = runCatching { root.findAccessibilityNodeInfosByText(appLabel).orEmpty() }
                .getOrDefault(emptyList())
            val screenWidth = resources.displayMetrics.widthPixels
            val screenHeight = resources.displayMetrics.heightPixels
            var card: AccessibilityNodeInfo? = null
            var bestArea = Int.MAX_VALUE

            for (match in matches) {
                var candidate: AccessibilityNodeInfo? = match
                var depth = 0
                while (candidate != null && depth < 8) {
                    val bounds = Rect()
                    candidate.getBoundsInScreen(bounds)
                    val width = bounds.width()
                    val height = bounds.height()
                    val area = width * height
                    if (width >= screenWidth * 0.55f &&
                        height >= screenHeight * 0.20f &&
                        area < screenWidth * screenHeight * 0.95f &&
                        area < bestArea) {
                        card = candidate
                        bestArea = area
                    }
                    candidate = candidate.parent
                    depth++
                }
            }

            val target = card
            if (target == null) {
                callback(false)
                return@postDelayed
            }
            val bounds = Rect()
            target.getBoundsInScreen(bounds)
            val x = bounds.centerX().toFloat().coerceIn(1f, (screenWidth - 2).toFloat())
            val startY = (bounds.bottom - 24).toFloat().coerceIn(1f, (screenHeight - 2).toFloat())
            val endY = (bounds.top + 24).toFloat().coerceIn(1f, (screenHeight - 2).toFloat())
            val path = Path().apply {
                moveTo(x, startY)
                lineTo(x, endY)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
                .build()
            val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    callback(true)
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    callback(false)
                }
            }, null)
            if (!accepted) callback(false)
        }, 850L)
    }

    companion object {
        @Volatile private var activeService: FridayAccessibilityService? = null

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, FridayAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            return splitter.any { ComponentName.unflattenFromString(it) == expected }
        }

        fun requestCloseApp(appLabel: String, callback: (Boolean) -> Unit): Boolean {
            val service = activeService ?: return false
            service.mainHandler.post { service.dismissTaskCard(appLabel, callback) }
            return true
        }

        fun performPhoneAction(action: Int): Boolean {
            val service = activeService ?: return false
            return service.performGlobalAction(action)
        }
    }
}
