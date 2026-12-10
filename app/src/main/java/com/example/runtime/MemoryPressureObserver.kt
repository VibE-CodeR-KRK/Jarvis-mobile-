package com.example.runtime

import android.content.ComponentCallbacks2
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class MemoryPressureLevel {
    NORMAL,
    MODERATE,
    LOW_CRITICAL,
    BACKGROUND_TRIM,
}

class MemoryPressureObserver {
    private val _events = MutableSharedFlow<MemoryPressureLevel>(extraBufferCapacity = 8)
    val events: SharedFlow<MemoryPressureLevel> = _events.asSharedFlow()

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        val mapped = when {
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> MemoryPressureLevel.LOW_CRITICAL
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> MemoryPressureLevel.BACKGROUND_TRIM
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_MODERATE -> MemoryPressureLevel.MODERATE
            else -> MemoryPressureLevel.NORMAL
        }
        if (mapped != MemoryPressureLevel.NORMAL) {
            _events.tryEmit(mapped)
        }
    }
}
