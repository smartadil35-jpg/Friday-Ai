package com.friday.videostudio

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Optional, owner-enabled FRIDAY navigation helper.
 * It reads the active accessibility tree only in response to explicit local voice actions.
 * No screen text is stored or sent to the FRIDAY server by this service.
 */
class FridayAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun isYouTubeForeground(): Boolean =
        rootInActiveWindow?.packageName?.toString() == "com.google.android.youtube"

    fun clickFirstVisibleLabel(labels: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        for (label in labels) {
            val target = findNodeByExactText(root, label) ?: continue
            var node: AccessibilityNodeInfo? = target
            repeat(6) {
                val current = node ?: return@repeat
                if (current.isClickable && current.isEnabled) {
                    if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                }
                node = current.parent
            }
        }
        return false
    }

    private fun findNodeByExactText(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
        if (node == null || node.isPassword) return null
        val wanted = target.trim()
        val text = node.text?.toString()?.trim().orEmpty()
        val description = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.equals(wanted, ignoreCase = true) || description.equals(wanted, ignoreCase = true)) return node
        for (index in 0 until node.childCount) {
            val found = findNodeByExactText(node.getChild(index), wanted)
            if (found != null) return found
        }
        return null
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun showRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun showNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun showQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun lockScreen(): Boolean = Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    fun showPowerDialog(): Boolean = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
    fun scrollDown(): Boolean = swipeContent(true)
    fun scrollUp(): Boolean = swipeContent(false)

    private fun swipeContent(fromBottom: Boolean): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels * 0.5f
        val startY = if (fromBottom) metrics.heightPixels * 0.78f else metrics.heightPixels * 0.28f
        val endY = if (fromBottom) metrics.heightPixels * 0.28f else metrics.heightPixels * 0.78f
        val path = Path().apply { moveTo(x, startY); lineTo(x, endY) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 450)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun isYouTubeForeground(): Boolean =
        rootInActiveWindow?.packageName?.toString() == "com.google.android.youtube"

    fun clickFirstVisibleLabel(labels: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        for (label in labels) {
            val target = findNodeByExactText(root, label) ?: continue
            var node: AccessibilityNodeInfo? = target
            for (step in 0 until 6) {
                val current = node ?: break
                if (current.isClickable && current.isEnabled &&
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                node = current.parent
            }
        }
        return false
    }

    private fun findNodeByExactText(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
        if (node == null || node.isPassword) return null
        val wanted = target.trim()
        val text = node.text?.toString()?.trim().orEmpty()
        val description = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.equals(wanted, ignoreCase = true) || description.equals(wanted, ignoreCase = true)) return node
        for (index in 0 until node.childCount) {
            val found = findNodeByExactText(node.getChild(index), wanted)
            if (found != null) return found
        }
        return null
    }

    fun clickVisibleLabel(label: String): Boolean {
        val targetText = label.trim()
        if (targetText.isBlank()) return false
        val sensitiveActions = listOf(
            "send", "pay", "purchase", "buy", "delete", "remove", "transfer",
            "publish", "upload", "submit", "confirm", "approve", "allow", "subscribe",
            "place order", "book now", "call now"
        )
        if (sensitiveActions.any { targetText.contains(it, ignoreCase = true) }) return false
        val root = rootInActiveWindow ?: return false
        val target = findNodeByText(root, targetText) ?: return false
        var node: AccessibilityNodeInfo? = target
        repeat(5) {
            if (node == null) return false
            val current = node!!
            if (current.isClickable && current.isEnabled) return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            node = current.parent
        }
        return false
    }

    fun setTextInFocusedField(value: String): Boolean {
        if (value.isBlank() || value.length > 240) return false
        val root = rootInActiveWindow ?: return false
        var field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (field == null) field = findFirstEditable(root)
        if (field == null || field.isPassword || !field.isEnabled) return false
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun readVisibleText(): String {
        val root = rootInActiveWindow ?: return "No readable app screen is active."
        val parts = linkedSetOf<String>()
        collectVisibleText(root, parts)
        val result = parts.joinToString(". ")
        return if (result.isBlank()) "No visible text found." else result.take(900)
    }

    private fun findNodeByText(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString().orEmpty()
        val description = node.contentDescription?.toString().orEmpty()
        if (text.contains(target, ignoreCase = true) || description.contains(target, ignoreCase = true)) return node
        for (index in 0 until node.childCount) {
            val found = findNodeByText(node.getChild(index), target)
            if (found != null) return found
        }
        return null
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isEnabled && !node.isPassword) return node
        for (index in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(index))
            if (found != null) return found
        }
        return null
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, parts: MutableSet<String>) {
        if (node == null || node.isPassword) return
        node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        for (index in 0 until node.childCount) collectVisibleText(node.getChild(index), parts)
    }

    companion object {
        @Volatile var instance: FridayAccessibilityService? = null
            private set
    }
}
