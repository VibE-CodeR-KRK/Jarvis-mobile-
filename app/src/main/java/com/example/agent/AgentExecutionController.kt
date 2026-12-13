package com.example.agent

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.example.domain.model.AgentActionLog
import com.example.domain.model.AgentStep
import com.example.domain.model.AgentStepStatus
import com.example.domain.model.SensitivityLevel
import java.util.UUID

class AgentExecutionController(private val context: Context) {
