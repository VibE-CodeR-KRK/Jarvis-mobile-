package com.example.agent

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.example.domain.model.ScreenUiElement
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveUiSnapshot(
    val packageName: String,
    val nodes: List<ScreenUiElement>,
)

class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive inspection only on explicit user request; no hidden continuous logging.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        _isConnected.value = false
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isConnected.value = false
        instance = null
        super.onDestroy()
    }

    companion object {
        private val PROTECTED_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.miui.securitycenter",
            "com.miui.packageinstaller",
            "com.miui.guardprovider",
            "com.lbe.security.miui",
            "com.xiaomi.account",
            "com.google.android.gms",
        )

        @Volatile
        private var instance: JarvisAccessibilityService? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isProtectedPackage(packageName: String): Boolean = packageName in PROTECTED_PACKAGES

        /**
         * Disabled in PALM V1: view-only MediaProjection screen understanding replaces
         * Accessibility-based UI inspection and automated actions.
         */
        fun captureVisibleSnapshot(): LiveUiSnapshot? = null
    }
}
