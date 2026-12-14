package com.example.agent

import android.content.Context
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.SensitivityLevel

/**
 * Policy gate for persisted audit actions in PALM V1.
 *
 * Installed-app enumeration, app launching, Accessibility UI reading, and automated
 * device control are intentionally excluded from PALM V1.
 */
class AgentExecutionController(@Suppress("UNUSED_PARAMETER") private val context: Context) {

    data class ApprovalResolution(
        val status: AgentStepStatus,
        val notice: String,
    )

    fun resolveApproval(action: AgentActionLog): ApprovalResolution {
        return resolveApprovalDecision(action.sensitivity, action.targetApp)
    }

    companion object {
        const val APP_LAUNCH_BLOCKED_NOTICE =
            "Automated app launching and device control are disabled in PALM V1. No app was launched."
        const val APPROVAL_RECORDED_NOTICE =
            "Decision recorded in the local audit log. PALM V1 does not launch apps or control your device."

        fun resolveApprovalDecision(
            sensitivity: SensitivityLevel,
            targetApp: String,
        ): ApprovalResolution {
            return if (sensitivity == SensitivityLevel.SENSITIVE_ACTION || targetApp.contains(".")) {
                ApprovalResolution(
                    status = AgentStepStatus.DENIED,
                    notice = APP_LAUNCH_BLOCKED_NOTICE,
                )
            } else {
                ApprovalResolution(
                    status = AgentStepStatus.COMPLETED,
                    notice = APPROVAL_RECORDED_NOTICE,
                )
            }
        }
    }
}
