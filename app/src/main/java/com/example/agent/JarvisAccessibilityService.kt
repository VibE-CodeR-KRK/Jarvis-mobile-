package com.example.agent

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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

        fun captureVisibleSnapshot(): LiveUiSnapshot? {
            val service = instance ?: return null
            val root = service.rootInActiveWindow ?: return null
            val pkg = root.packageName?.toString().orEmpty()
            if (isProtectedPackage(pkg)) {
                root.recycle()
                return LiveUiSnapshot(pkg, emptyList())
            }
            val collected = mutableListOf<ScreenUiElement>()
            collectNodes(root, collected, maxNodes = 25)
            root.recycle()
            return LiveUiSnapshot(packageName = pkg.ifBlank { "unknown" }, nodes = collected)
        }

        fun clickNodeByText(targetLabel: String): Boolean {
            val service = instance ?: return false
            val root = service.rootInActiveWindow ?: return false
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg in PROTECTED_PACKAGES) {
                root.recycle()
                return false
            }
            return try {
                val matches = root.findAccessibilityNodeInfosByText(targetLabel)
                val target = matches?.firstOrNull { !it.isPassword && (it.isClickable || it.parent?.isClickable == true) }
                if (target != null) {
                    if (target.isClickable) target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    else target.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
                } else {
                    false
                }
            } finally {
                root.recycle()
            }
        }

        private fun collectNodes(
            node: AccessibilityNodeInfo,
            out: MutableList<ScreenUiElement>,
            maxNodes: Int,
        ) {
            if (out.size >= maxNodes) return
            if (node.isPassword) return // Never inspect password inputs

            val label = node.text?.toString()?.trim()
                ?: node.contentDescription?.toString()?.trim()
                ?: ""

            if (label.isNotBlank() && node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val role = node.className?.toString()?.substringAfterLast('.') ?: "View"
                out += ScreenUiElement(
                    id = "node_${out.size + 1}",
                    role = role,
                    label = label.take(60),
                    boundsSummary = "[${rect.left},${rect.top},${rect.right},${rect.bottom}]",
                    isInteractive = node.isClickable || node.isCheckable || node.isEditable,
                )
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                collectNodes(child, out, maxNodes)
                child.recycle()
                if (out.size >= maxNodes) break
            }
        }
    }
}
