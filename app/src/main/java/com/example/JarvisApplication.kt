package com.example

import android.app.Application
import android.content.res.Configuration
import com.example.agent.AgentExecutionController
import com.example.attachments.AttachmentRepository
import com.example.data.local.JarvisDatabase
import com.example.data.repository.MemoryRepository
import com.example.data.repository.ModelStorageRepository
import com.example.runtime.HardwareTelemetryProvider
import com.example.runtime.LlamaCppInferenceRuntime
import com.example.runtime.MemoryPressureObserver
import com.example.runtime.RuntimeManager
import com.example.screen.ScreenIntelligenceController
import com.example.voice.OfflineVoiceController

class JarvisApplication : Application() {

    lateinit var database: JarvisDatabase
        private set
    lateinit var memoryRepository: MemoryRepository
        private set
    lateinit var attachmentRepository: AttachmentRepository
        private set
    lateinit var telemetryProvider: HardwareTelemetryProvider
        private set
    lateinit var memoryPressureObserver: MemoryPressureObserver
        private set
    lateinit var modelStorageRepository: ModelStorageRepository
        private set
    lateinit var runtimeManager: RuntimeManager
        private set
    lateinit var voiceController: OfflineVoiceController
        private set
    lateinit var screenController: ScreenIntelligenceController
        private set
    lateinit var agentController: AgentExecutionController
        private set
    lateinit var webSearchClient: com.example.search.WebSearchClient
        private set
    lateinit var apiKeyVault: com.example.online.ApiKeyVault
        private set
    lateinit var onlineApiClient: com.example.online.OnlineApiClient
        private set
    lateinit var piperVoiceManager: com.example.voice.PiperVoiceManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = JarvisDatabase.getInstance(this)
        memoryRepository = MemoryRepository(
            conversationDao = database.conversationDao(),
            memoryFactDao = database.memoryFactDao(),
            preferenceDao = database.preferenceDao(),
            agentAuditDao = database.agentAuditDao(),
        )
        attachmentRepository = AttachmentRepository(
            context = this,
            attachmentDao = database.attachmentDao(),
        )
        telemetryProvider = HardwareTelemetryProvider(this)
        memoryPressureObserver = MemoryPressureObserver()
        modelStorageRepository = ModelStorageRepository(
            context = this,
            installedModelDao = database.installedModelDao(),
            telemetryProvider = telemetryProvider,
        )
        val llamaRuntime = LlamaCppInferenceRuntime(telemetryProvider = telemetryProvider)
        runtimeManager = RuntimeManager(
            llamaRuntime = llamaRuntime,
            telemetryProvider = telemetryProvider,
            memoryPressureObserver = memoryPressureObserver,
        )
        voiceController = OfflineVoiceController(this)
        screenController = ScreenIntelligenceController(this)
        agentController = AgentExecutionController(this)
        webSearchClient = com.example.search.WebSearchClient()
        apiKeyVault = com.example.online.ApiKeyVault.createDefault(this)
        onlineApiClient = com.example.online.OnlineApiClient(
            connectivityChecker = com.example.online.AndroidConnectivityChecker(this),
        )
        piperVoiceManager = com.example.voice.PiperVoiceManager(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        memoryPressureObserver.onTrimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        memoryPressureObserver.onTrimMemory(TRIM_MEMORY_COMPLETE)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
    }
}
