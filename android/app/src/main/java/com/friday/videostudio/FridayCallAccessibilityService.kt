package com.friday.videostudio

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque

/**
 * Optional user-enabled accessibility bridge for pressing the visible end-call
 * control in the phone's in-call UI. Android does not expose a public API for
 * ordinary apps to disconnect cellular calls directly.
 */
class FridayCallAccessibilityService : AccessibilityService() {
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

    private fun clickEndCall(): Boolean {
        val root = rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val label = buildString {
                append(node.text ?: "")
                append(" ")
                append(node.contentDescription ?: "")
                append(" ")
                append(node.viewIdResourceName ?: "")
            }.lowercase()
            val isEndCall = label.contains("end call") ||
                label.contains("hang up") ||
                label.contains("disconnect call") ||
                label.contains("call end") ||
                label.contains("कॉल काट") ||
                label.contains("कॉल समाप्त") ||
                label.contains("कॉल डिस्कनेक्ट") ||
                label.contains("call_end") ||
                label.contains("end_call")
            if (isEndCall) {
                var target: AccessibilityNodeInfo? = node
                repeat(5) {
                    val candidate = target ?: return@repeat
                    if (candidate.isClickable && candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                    target = candidate.parent
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(queue::addLast)
            }
        }
        return false
    }

    companion object {
        @Volatile private var activeService: FridayCallAccessibilityService? = null

        fun endActiveCall(): Boolean = activeService?.clickEndCall() ?: false
    }
}
