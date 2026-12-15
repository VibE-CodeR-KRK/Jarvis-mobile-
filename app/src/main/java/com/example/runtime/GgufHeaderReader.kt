package com.example.runtime

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class GgufMetadata(
    val version: Int,
    val tensorCount: Long,
    val kvCount: Long,
    val architecture: String?,
    val modelName: String?,
    val contextLength: Int?,
    val chatTemplate: String?,
)

/**
 * Pure Kotlin parser for GGUF v2/v3 headers and selected metadata keys.
 * Validates magic bytes (0x46554747 / "GGUF") and extracts architecture & chat templates
 * directly from disk without loading tensor payloads into RAM.
 */
object GgufHeaderReader {

    private const val GGUF_MAGIC_LE = 0x46554747 // "GGUF" in little-endian
    private const val MAX_METADATA_SCAN = 256
    private const val MAX_TENSOR_COUNT = 250_000L
    private const val MAX_KV_COUNT = 100_000L
    private const val MAX_ARRAY_COUNT = 2_000_000L

    val SUPPORTED_LLAMA_ARCHITECTURES = setOf(
        "llama",
        "qwen2",
        "qwen2moe",
        "qwen3",
        "phi2",
        "phi3",
        "gemma",
        "gemma2",
        "gemma3",
        "mistral",
        "starcoder2",
        "smollm",
        "deepseek2",
        "command-r",
        "internlm2",
        "olmo2",
        "granite",
    )

    fun isSupportedLlamaArchitecture(architecture: String?): Boolean {
        val normalized = architecture?.trim()?.lowercase() ?: return false
        return normalized in SUPPORTED_LLAMA_ARCHITECTURES
    }

    fun validateForLlamaCpp(file: File, allowStagingFile: Boolean = false): Result<GgufMetadata> = runCatching {
        if (!allowStagingFile) {
            require(!file.name.endsWith(".part", ignoreCase = true)) {
                "Partially downloaded .part file cannot be validated or loaded."
            }
        }
        val meta = readHeader(file).getOrThrow()
        require(meta.tensorCount > 0L) {
            "GGUF file contains zero tensors."
        }
        require(isSupportedLlamaArchitecture(meta.architecture)) {
            "Unsupported or missing GGUF general.architecture '${meta.architecture ?: "unknown"}' for llama.cpp."
        }
        meta
    }

    /**
     * Validates a multimodal projector (`mmproj`) GGUF binary for `mtmd`.
     * Accepts vision projector architectures such as `clip` while still rejecting `.part`,
     * bad magic/version, or empty-tensor binaries.
     */
    fun validateMmprojForMtmd(file: File, allowStagingFile: Boolean = false): Result<GgufMetadata> = runCatching {
        if (!allowStagingFile) {
            require(!file.name.endsWith(".part", ignoreCase = true)) {
                "Partially downloaded .part file cannot be validated or loaded."
            }
        }
        val meta = readHeader(file).getOrThrow()
        require(meta.tensorCount > 0L) {
            "Vision projector GGUF file contains zero tensors."
        }
        val arch = meta.architecture?.trim()?.lowercase().orEmpty()
        require(arch.isNotEmpty()) {
            "Vision projector GGUF is missing general.architecture metadata."
        }
        meta
    }

    fun readHeader(file: File): Result<GgufMetadata> = runCatching {
        require(file.exists() && file.length() >= 24L) {
            "GGUF file missing or truncated: ${file.name}"
        }
        DataInputStream(BufferedInputStream(FileInputStream(file), 32 * 1024)).use { input ->
            val magic = readIntLE(input)
            require(magic == GGUF_MAGIC_LE) {
                "Invalid GGUF magic header: 0x${magic.toUInt().toString(16)}"
            }
            val version = readIntLE(input)
            require(version in 2..3) {
                "Unsupported GGUF version: $version"
            }
            val tensorCount = readLongLE(input)
            require(tensorCount in 0L..MAX_TENSOR_COUNT) {
                "Invalid GGUF tensor count: $tensorCount"
            }
            val kvCount = readLongLE(input)
            require(kvCount in 0L..MAX_KV_COUNT) {
                "Invalid GGUF metadata KV count: $kvCount"
            }

            var architecture: String? = null
            var modelName: String? = null
            val contextLengthsByKey = mutableMapOf<String, Int>()
            var chatTemplate: String? = null

            val scanCount = kvCount.coerceAtMost(MAX_METADATA_SCAN.toLong()).toInt()
            for (i in 0 until scanCount) {
                val key = readGgufString(input)
                val valueType = readIntLE(input)
                when {
                    key == "general.architecture" && valueType == 8 -> {
                        architecture = readGgufString(input)
                    }
                    key == "general.name" && valueType == 8 -> {
                        modelName = readGgufString(input)
                    }
                    key == "tokenizer.chat_template" && valueType == 8 -> {
                        chatTemplate = readGgufString(input)
                    }
                    key.endsWith(".context_length") && (valueType == 4 || valueType == 5) -> {
                        val ctx = readIntLE(input)
                        if (ctx > 0) contextLengthsByKey[key] = ctx
                    }
                    else -> skipValue(input, valueType)
                }
            }

            val resolvedCtx = architecture?.let { arch -> contextLengthsByKey["$arch.context_length"] }
                ?: contextLengthsByKey.values.firstOrNull()

            GgufMetadata(
                version = version,
                tensorCount = tensorCount,
                kvCount = kvCount,
                architecture = architecture,
                modelName = modelName,
                contextLength = resolvedCtx,
                chatTemplate = chatTemplate,
            )
        }
    }

    private fun readIntLE(input: DataInputStream): Int {
        val bytes = ByteArray(4)
        input.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun readLongLE(input: DataInputStream): Long {
        val bytes = ByteArray(8)
        input.readFully(bytes)
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).long
    }

    private fun readGgufString(input: DataInputStream): String {
        val len = readLongLE(input)
        if (len < 0 || len > 1_048_576L) throw EOFException("Unbounded GGUF string length: $len")
        val bytes = ByteArray(len.toInt())
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun skipBytesExact(input: DataInputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped <= 0) {
                if (input.read() == -1) throw EOFException("Unexpected EOF skipping GGUF value")
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    private fun skipValue(input: DataInputStream, valueType: Int) {
        when (valueType) {
            0, 1, 7 -> skipBytesExact(input, 1) // uint8, int8, bool
            2, 3 -> skipBytesExact(input, 2) // uint16, int16
            4, 5, 6 -> skipBytesExact(input, 4) // uint32, int32, float32
            8 -> {
                val len = readLongLE(input)
                if (len < 0 || len > 16_777_216L) throw EOFException("Invalid GGUF string length: $len")
                skipBytesExact(input, len)
            }
            9 -> {
                val elemType = readIntLE(input)
                val count = readLongLE(input)
                if (count < 0 || count > MAX_ARRAY_COUNT) throw EOFException("Invalid GGUF array length: $count")
                for (i in 0 until count) {
                    skipValue(input, elemType)
                }
            }
            10, 11, 12 -> skipBytesExact(input, 8) // uint64, int64, float64
            else -> throw IllegalArgumentException("Unknown GGUF metadata type: $valueType")
        }
    }
}
