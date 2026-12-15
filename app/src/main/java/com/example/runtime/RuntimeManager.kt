package com.example.runtime

import com.example.data.local.MemoryFactEntity
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

class RuntimeManager(
    private val llamaRuntime: LocalInferenceRuntime,
    private val telemetryProvider: SystemTelemetryReader,
    private val memoryPressureObserver: MemoryPressureObserver,
    private val idleDelayMillis: (Int) -> Long = { minutes -> minutes * 60_000L },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycleMutex = Mutex()
    private val policyLock = Any()

    private val _activeModel = MutableStateFlow<LocalModelSpec?>(null)
    val activeModel: StateFlow<LocalModelSpec?> = _activeModel.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _isVisionReady = MutableStateFlow(false)
    val isVisionReady: StateFlow<Boolean> = _isVisionReady.asStateFlow()

    private val _runtimeNotices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val runtimeNotices: SharedFlow<String> = _runtimeNotices.asSharedFlow()

    private var idleUnloadJob: Job? = null
    private var activeGenerationJob: Job? = null
    private var activeGenerationId: Long = 0L
    private var nextGenerationId: Long = 0L
    private var activeConfig: InferenceConfig = InferenceConfig()
    private var pendingConfig: InferenceConfig? = null
    private var autoUnloadMinutes: Int = 10

    private data class GenerationSession(
        val id: Long,
        val model: LocalModelSpec,
        val config: InferenceConfig,
    )

    init {
        scope.launch {
            memoryPressureObserver.events.collect { pressure ->
                if (pressure == MemoryPressureLevel.LOW_CRITICAL && _activeModel.value != null) {
                    unloadActiveModel("Android reported critical memory pressure; unloaded model weights to prevent LMK kill.")
                }
            }
        }
    }

    fun isNativeLlamaAvailable(): Boolean = llamaRuntime.isRuntimeAvailable()

    fun updatePolicy(autoUnloadMinutes: Int, config: InferenceConfig) {
        val shouldResetTimer = synchronized(policyLock) {
            val timeoutChanged = this.autoUnloadMinutes != autoUnloadMinutes
            this.autoUnloadMinutes = autoUnloadMinutes
            if (_isGenerating.value || activeGenerationId != 0L) {
                this.pendingConfig = config
            } else {
                this.activeConfig = config
                this.pendingConfig = null
            }
            timeoutChanged && _activeModel.value != null && !_isGenerating.value && activeGenerationId == 0L
        }
        if (shouldResetTimer) {
            resetIdleTimer()
        }
    }

    suspend fun loadModel(model: LocalModelSpec, config: InferenceConfig): ModelLoadResult {
        if (model.compatibleBackend == RuntimeBackend.LITERT_LM) {
            return ModelLoadResult.IncompatibleRuntime(
                "LiteRT-LM (.task/.tflite) is deferred until Phase P2. Select a .gguf model for llama.cpp."
            )
        }
        return lifecycleMutex.withLock {
            val jobToJoin = synchronized(policyLock) {
                idleUnloadJob?.cancel()
                idleUnloadJob = null
                activeGenerationId = 0L
                activeGenerationJob.also { activeGenerationJob = null }
            }
            cancelAndJoinIfExternal(jobToJoin)
            if (_activeModel.value != null) {
                llamaRuntime.unloadModel()
                _activeModel.value = null
                _isVisionReady.value = false
            }
            synchronized(policyLock) {
                _isGenerating.value = false
                activeConfig = config
                pendingConfig = null
            }
            val result = llamaRuntime.loadModel(model, config)
            if (result is ModelLoadResult.Loaded) {
                _activeModel.value = model.copy(isLoaded = true)
                _isVisionReady.value = false
                resetIdleTimer()
            }
            result
        }
    }

    data class ModelSwitchResult(
        val result: ModelLoadResult,
        val previousModel: LocalModelSpec? = null,
        val restoredPrevious: Boolean = false,
        val restoreError: String? = null,
    )

    /**
     * Switches models safely without resetting the chat:
     * 1. Rejects incompatible or uninstalled targets without unloading the active model.
     * 2. Stops active generation cleanly.
     * 3. Unloads the previous model so physical RAM is freed before checking the new model.
     * 4. Runs RAM checks and loads the new model.
     * 5. On failure, attempts to restore the previous model and reports what happened.
     */
    suspend fun switchModel(model: LocalModelSpec, config: InferenceConfig): ModelSwitchResult {
        if (model.compatibleBackend == RuntimeBackend.LITERT_LM) {
            return ModelSwitchResult(
                result = ModelLoadResult.IncompatibleRuntime(
                    "This model format is not supported in this version."
                ),
                previousModel = _activeModel.value,
                restoredPrevious = _activeModel.value != null,
            )
        }
        if (!model.isInstalledOnDisk || model.localFilePath.isNullOrBlank()) {
            return ModelSwitchResult(
                result = ModelLoadResult.NotInstalled(
                    "This model is not downloaded yet. Open Models to install it first."
                ),
                previousModel = _activeModel.value,
                restoredPrevious = _activeModel.value != null,
            )
        }
        return lifecycleMutex.withLock {
            val previousModel = _activeModel.value
            if (previousModel?.id == model.id) {
                return@withLock ModelSwitchResult(
                    result = ModelLoadResult.Loaded(
                        model = previousModel,
                        allocatedMb = (previousModel.estimatedRamGb * 1024f).toInt(),
                    ),
                    previousModel = previousModel,
                )
            }
            val previousConfig = synchronized(policyLock) { activeConfig }
            val jobToJoin = synchronized(policyLock) {
                idleUnloadJob?.cancel()
                idleUnloadJob = null
                activeGenerationId = 0L
                activeGenerationJob.also { activeGenerationJob = null }
            }
            cancelAndJoinIfExternal(jobToJoin)

            if (previousModel != null) {
                llamaRuntime.unloadModel()
                _activeModel.value = null
                _isVisionReady.value = false
            }
            synchronized(policyLock) {
                _isGenerating.value = false
                activeConfig = config
                pendingConfig = null
            }

            val loadResult = llamaRuntime.loadModel(model, config)
            if (loadResult is ModelLoadResult.Loaded) {
                _activeModel.value = model.copy(isLoaded = true)
                _isVisionReady.value = false
                resetIdleTimer()
                return@withLock ModelSwitchResult(
                    result = loadResult,
                    previousModel = previousModel,
                )
            }

            if (previousModel == null) {
                return@withLock ModelSwitchResult(result = loadResult)
            }

            val restoreResult = llamaRuntime.loadModel(previousModel, previousConfig)
            if (restoreResult is ModelLoadResult.Loaded) {
                _activeModel.value = previousModel.copy(isLoaded = true)
                synchronized(policyLock) {
                    activeConfig = previousConfig
                    pendingConfig = null
                }
                resetIdleTimer()
                ModelSwitchResult(
                    result = loadResult,
                    previousModel = previousModel,
                    restoredPrevious = true,
                )
            } else {
                _activeModel.value = null
                val restoreErr = when (restoreResult) {
                    is ModelLoadResult.InsufficientRam ->
                        "not enough free memory (${"%.1f".format(restoreResult.availableMb / 1024f)} GB free)"
                    is ModelLoadResult.LoadError -> restoreResult.reason
                    is ModelLoadResult.NativeUnavailable -> "on-device AI engine missing"
                    is ModelLoadResult.NotInstalled -> "model files missing"
                    is ModelLoadResult.IncompatibleRuntime -> restoreResult.reason
                    is ModelLoadResult.Loaded -> null
                }
                ModelSwitchResult(
                    result = loadResult,
                    previousModel = previousModel,
                    restoredPrevious = false,
                    restoreError = restoreErr,
                )
            }
        }
    }

    fun streamCompletion(
        prompt: String,
        injectedMemories: List<MemoryFactEntity>,
        screenContext: ScreenCaptureContext?,
        history: List<ChatTurn> = emptyList(),
        extraUserContext: List<String> = emptyList(),
        attachmentContext: com.example.attachments.AttachmentPromptContext? = null,
        visionImage: VisionImageInput? = null,
        webSearchContext: com.example.search.WebSearchPromptContext? = null,
    ): Flow<InferenceChunk> = flow {
        val session = lifecycleMutex.withLock {
            val model = _activeModel.value
                ?: error("No GGUF model loaded in RAM.")
            synchronized(policyLock) {
                idleUnloadJob?.cancel()
                idleUnloadJob = null
                pendingConfig?.let {
                    activeConfig = it
                    pendingConfig = null
                }
                val genId = ++nextGenerationId
                activeGenerationId = genId
                _isGenerating.value = true
                GenerationSession(id = genId, model = model, config = activeConfig)
            }
        }
        try {
            emitAll(
                llamaRuntime.streamCompletion(
                    prompt = prompt,
                    model = session.model,
                    config = session.config,
                    injectedMemories = injectedMemories,
                    screenContext = screenContext,
                    history = history,
                    extraUserContext = extraUserContext,
                    attachmentContext = attachmentContext,
                    visionImage = visionImage,
                    webSearchContext = webSearchContext,
                )
            )
        } finally {
            withContext(NonCancellable) {
                val shouldReset = synchronized(policyLock) {
                    if (activeGenerationId == session.id) {
                        activeGenerationId = 0L
                        activeGenerationJob = null
                        _isGenerating.value = false
                        pendingConfig?.let {
                            activeConfig = it
                            pendingConfig = null
                        }
                        true
                    } else {
                        false
                    }
                }
                if (shouldReset) {
                    resetIdleTimer()
                }
            }
        }
    }

    fun registerGenerationJob(job: Job) {
        synchronized(policyLock) {
            if (!job.isCompleted) {
                activeGenerationJob = job
            }
        }
    }

    suspend fun cancelGeneration(expectedJob: Job? = null) {
        val jobToJoin = synchronized(policyLock) {
            if (expectedJob != null && activeGenerationJob != null && activeGenerationJob !== expectedJob) {
                return
            }
            val target = expectedJob ?: activeGenerationJob
            if (expectedJob == null || activeGenerationJob === expectedJob) {
                activeGenerationJob = null
                activeGenerationId = 0L
            }
            target
        }
        cancelAndJoinIfExternal(jobToJoin)
        val shouldReset = synchronized(policyLock) {
            if (activeGenerationId == 0L) {
                _isGenerating.value = false
                pendingConfig?.let {
                    activeConfig = it
                    pendingConfig = null
                }
                true
            } else {
                false
            }
        }
        if (shouldReset) {
            resetIdleTimer()
        }
    }

    suspend fun unloadActiveModel(reason: String = "Model unloaded and native memory reclaimed.") {
        synchronized(policyLock) {
            idleUnloadJob?.cancel()
            idleUnloadJob = null
        }
        unloadActiveModelLocked(reason, onlyIfIdle = false)
    }

    private suspend fun unloadActiveModelLocked(reason: String, onlyIfIdle: Boolean) {
        lifecycleMutex.withLock {
            if (onlyIfIdle) {
                val isBusy = synchronized(policyLock) {
                    _isGenerating.value || activeGenerationId != 0L
                }
                if (!coroutineContext.isActive || isBusy) return
            } else {
                val jobToJoin = synchronized(policyLock) {
                    idleUnloadJob?.cancel()
                    idleUnloadJob = null
                    activeGenerationId = 0L
                    activeGenerationJob.also { activeGenerationJob = null }
                }
                cancelAndJoinIfExternal(jobToJoin)
            }
            if (_activeModel.value != null) {
                llamaRuntime.unloadModel()
                _activeModel.value = null
                _isVisionReady.value = false
                synchronized(policyLock) {
                    _isGenerating.value = false
                    idleUnloadJob?.cancel()
                    idleUnloadJob = null
                }
                _runtimeNotices.tryEmit(reason)
            }
        }
    }

    suspend fun loadVisionProjector(mmprojPath: String): Result<Unit> = lifecycleMutex.withLock {
        if (_activeModel.value == null) {
            _isVisionReady.value = false
            return@withLock Result.failure(IllegalStateException("Load a model before enabling vision."))
        }
        val threads = synchronized(policyLock) { activeConfig.threads }
        val result = llamaRuntime.loadVisionProjector(mmprojPath, threads = threads)
        _isVisionReady.value = result.isSuccess
        result
    }

    suspend fun unloadVisionProjector() = lifecycleMutex.withLock {
        llamaRuntime.unloadVisionProjector()
        _isVisionReady.value = false
    }

    private suspend fun cancelAndJoinIfExternal(job: Job?) {
        if (job != null && job !== coroutineContext[Job]) {
            job.cancelAndJoin()
        }
    }

    private fun resetIdleTimer() {
        synchronized(policyLock) {
            idleUnloadJob?.cancel()
            idleUnloadJob = null
            val minutes = autoUnloadMinutes
            if (minutes <= 0 || _activeModel.value == null || _isGenerating.value || activeGenerationId != 0L) {
                return
            }
            idleUnloadJob = scope.launch {
                delay(idleDelayMillis(minutes))
                val stillIdle = synchronized(policyLock) {
                    !_isGenerating.value && activeGenerationId == 0L
                }
                if (stillIdle && _activeModel.value != null) {
                    val availMb = telemetryProvider.readCurrentAvailableRamMb()
                    unloadActiveModelLocked(
                        reason = "Auto-unloaded model after ${minutes}m idle (free RAM now ~${availMb} MB).",
                        onlyIfIdle = true,
                    )
                }
            }
        }
    }
}
