package com.friday.videostudio

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Optional, user-enabled voice navigation helper.
 * It does not inspect screen text, capture the display, or click arbitrary controls.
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

    fun goBack() { performGlobalAction(GLOBAL_ACTION_BACK) }
    fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }
    fun showRecents() { performGlobalAction(GLOBAL_ACTION_RECENTS) }

    companion object {
        @Volatile var instance: FridayAccessibilityService? = null
            private set
    }
}
