package com.example.agent

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStep
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.SensitivityLevel
import java.util.UUID

data class LaunchableAppEntry(
    val label: String,
    val packageName: String,
)

class AgentExecutionController(private val context: Context) {

    fun isAccessibilityServiceEnabled(): Boolean {
        if (JarvisAccessibilityService.isConnected.value) return true
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        return enabled.any {
            it.resolveInfo.serviceInfo.packageName == context.packageName &&
                it.resolveInfo.serviceInfo.name == JarvisAccessibilityService::class.java.name
        }
    }

    fun openAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun queryLaunchableApps(limit: Int = 12): List<LaunchableAppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val pm = context.packageManager
        val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return resolved
            .asSequence()
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                LaunchableAppEntry(
                    label = it.loadLabel(pm).toString(),
                    packageName = it.activityInfo.packageName,
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .take(limit)
            .toList()
    }

    fun executeReadVisibleUiTree(): AgentActionLog {
        val enabled = isAccessibilityServiceEnabled()
        val snapshot = if (enabled) JarvisAccessibilityService.captureVisibleSnapshot() else null
        return if (!enabled || snapshot == null) {
            AgentActionLog(
                id = "act-${UUID.randomUUID().toString().take(8)}",
                title = "Inspect Visible Accessibility Tree",
                targetApp = "Android UI",
                description = "Blocked: JarvisAccessibilityService is not enabled in Android Settings.",
                steps = listOf(
                    AgentStep("Check AccessibilityService binding", "Not enabled in OS Settings", false),
                ),
                status = AgentStepStatus.DENIED,
                sensitivity = SensitivityLevel.READ_ONLY,
                timestampLabel = "Just now",
            )
        } else {
            AgentActionLog(
                id = "act-${UUID.randomUUID().toString().take(8)}",
                title = "Inspect Visible UI Tree",
                targetApp = snapshot.packageName,
                description = "Extracted ${snapshot.nodes.size} non-password UI nodes locally.",
                steps = listOf(
                    AgentStep("Verify AccessibilityService", "Active binding verified", true),
                    AgentStep("Read rootInActiveWindow", "${snapshot.nodes.size} visible nodes", true),
                ),
                status = AgentStepStatus.COMPLETED,
                sensitivity = SensitivityLevel.READ_ONLY,
                timestampLabel = "Just now",
                durationMs = 45,
            )
        }
    }

    fun buildSensitiveLaunchProposal(targetApp: LaunchableAppEntry): AgentActionLog {
        return AgentActionLog(
            id = "act-${UUID.randomUUID().toString().take(8)}",
            title = "Launch ${targetApp.label}",
            targetApp = targetApp.packageName,
            description = "User-directed app launch via Android PackageManager Intent. Requires confirmation when confirmation gate is enabled.",
            steps = listOf(
                AgentStep("Resolve launcher Intent", targetApp.packageName, true),
                AgentStep("Start target Activity", "Awaiting confirmation", false),
            ),
            status = AgentStepStatus.AWAITING_CONFIRMATION,
            sensitivity = SensitivityLevel.SENSITIVE_ACTION,
            timestampLabel = "Pending",
            confirmationPrompt = "Allow JARVIS to open ${targetApp.label} (${targetApp.packageName})?",
        )
    }

    fun launchApprovedPackage(packageName: String): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return true
    }
}
