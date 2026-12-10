package com.example.runtime

import com.example.data.local.MemoryFactEntity
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.RuntimeBackend
import com.example.domain.model.ScreenCaptureContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RuntimeManager(
    private val llamaRuntime: LocalInferenceRuntime,
    private val telemetryProvider: SystemTelemetryReader,
    private val memoryPressureObserver: MemoryPressureObserver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycleMutex = Mutex()

    private val _activeModel = MutableStateFlow<LocalModelSpec?>(null)
    val activeModel: StateFlow<LocalModelSpec?> = _activeModel.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _runtimeNotices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val runtimeNotices: SharedFlow<String> = _runtimeNotices.asSharedFlow()

    private var idleUnloadJob: Job? = null
    private var activeGenerationJob: Job? = null
    private var activeConfig: InferenceConfig = InferenceConfig()
    private var autoUnloadMinutes: Int = 10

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
        this.autoUnloadMinutes = autoUnloadMinutes
        this.activeConfig = config
        if (_activeModel.value != null) {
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
            activeConfig = config
            val result = llamaRuntime.loadModel(model, config)
            if (result is ModelLoadResult.Loaded) {
                _activeModel.value = model.copy(isLoaded = true)
                resetIdleTimer()
            }
            result
        }
    }

    fun streamCompletion(
        prompt: String,
        injectedMemories: List<MemoryFactEntity>,
        screenContext: ScreenCaptureContext?,
    ): Flow<InferenceChunk> {
        val model = _activeModel.value
            ?: error("No GGUF model loaded in RAM.")
        idleUnloadJob?.cancel()
        _isGenerating.value = true
        return llamaRuntime.streamCompletion(
            prompt = prompt,
            model = model,
            config = activeConfig,
            injectedMemories = injectedMemories,
            screenContext = screenContext,
        ).onCompletion {
            _isGenerating.value = false
            resetIdleTimer()
        }
    }

    fun registerGenerationJob(job: Job) {
        activeGenerationJob = job
    }

    suspend fun cancelGeneration() {
        activeGenerationJob?.cancel()
        _isGenerating.value = false
    }

    suspend fun unloadActiveModel(reason: String = "Model unloaded and native memory reclaimed.") {
        idleUnloadJob?.cancel()
        activeGenerationJob?.cancel()
        lifecycleMutex.withLock {
            if (_activeModel.value != null) {
                llamaRuntime.unloadModel()
                _activeModel.value = null
                _isGenerating.value = false
                _runtimeNotices.tryEmit(reason)
            }
        }
    }

    private fun resetIdleTimer() {
        idleUnloadJob?.cancel()
        val minutes = autoUnloadMinutes
        if (minutes <= 0 || _activeModel.value == null) return
        idleUnloadJob = scope.launch {
            delay(minutes * 60_000L)
            if (!_isGenerating.value && _activeModel.value != null) {
                val availMb = telemetryProvider.readCurrentAvailableRamMb()
                unloadActiveModel("Auto-unloaded model after ${minutes}m idle (free RAM now ~${availMb} MB).")
            }
        }
    }
}
