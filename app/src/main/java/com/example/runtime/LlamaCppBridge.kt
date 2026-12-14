package com.example.runtime

fun interface NativeTokenCallback {
    fun onTokenBytes(bytes: ByteArray, isFirstToken: Boolean)
}

interface NativeLlamaBridge {
    fun isNativeLibraryLoaded(): Boolean
    fun loadErrorReason(): String?
    fun loadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        kvQuant: String,
        useMmap: Boolean,
    ): Long

    fun startCompletion(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        callback: NativeTokenCallback,
    ): Int

    fun requestCancel(handle: Long)
    fun unloadModel(handle: Long)
    fun readChatTemplate(handle: Long): String?
}

object LlamaCppBridge : NativeLlamaBridge {

    private var nativeLoaded: Boolean = false
    private var loadFailure: String? = null

    init {
        try {
            System.loadLibrary("jarvis_llama")
            nativeLoaded = true
        } catch (t: UnsatisfiedLinkError) {
            nativeLoaded = false
            loadFailure = t.message ?: "libjarvis_llama.so is not packaged in this APK (NDK build required)."
        } catch (t: Throwable) {
            nativeLoaded = false
            loadFailure = t.message
        }
    }

    override fun isNativeLibraryLoaded(): Boolean = nativeLoaded
    override fun loadErrorReason(): String? = loadFailure

    override fun loadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        kvQuant: String,
        useMmap: Boolean,
    ): Long {
        if (!nativeLoaded) return 0L
        return nativeLoadModel(modelPath, nCtx, nThreads, nBatch, kvQuant, useMmap)
    }

    override fun startCompletion(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        callback: NativeTokenCallback,
    ): Int {
        if (!nativeLoaded) return -100
        return nativeStartCompletion(handle, prompt.toByteArray(Charsets.UTF_8), maxTokens, callback)
    }

    override fun requestCancel(handle: Long) {
        if (nativeLoaded && handle != 0L) {
            nativeRequestCancel(handle)
        }
    }

    override fun unloadModel(handle: Long) {
        if (nativeLoaded && handle != 0L) {
            nativeUnloadModel(handle)
        }
    }

    override fun readChatTemplate(handle: Long): String? {
        if (!nativeLoaded || handle == 0L) return null
        return nativeReadChatTemplate(handle)
    }

    private external fun nativeLoadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nBatch: Int,
        kvQuant: String,
        useMmap: Boolean,
    ): Long

    private external fun nativeStartCompletion(
        handle: Long,
        promptUtf8: ByteArray,
        maxTokens: Int,
        callback: NativeTokenCallback,
    ): Int

    private external fun nativeRequestCancel(handle: Long)
    private external fun nativeUnloadModel(handle: Long)
    private external fun nativeReadChatTemplate(handle: Long): String?
}
