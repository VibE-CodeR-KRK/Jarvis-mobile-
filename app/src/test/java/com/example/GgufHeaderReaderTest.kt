package com.example

import com.example.runtime.GgufHeaderReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class GgufHeaderReaderTest {

    @Test
    fun `parses valid gguf v3 header and extracts architecture context and chat template`() {
        val tempDir = Files.createTempDirectory("gguf-test").toFile()
        try {
            val file = File(tempDir, "qwen25.gguf")
            file.writeBytes(
                buildSyntheticGguf(
                    version = 3,
                    tensorCount = 196L,
                    architecture = "qwen2",
                    modelName = "Qwen2.5-1.5B-Instruct",
                    contextLength = 32768,
                    chatTemplate = "<|im_start|>user\n{{prompt}}<|im_end|>",
                )
            )

            val result = GgufHeaderReader.readHeader(file)
            assertTrue(result.isSuccess)
            val meta = result.getOrThrow()
            assertEquals(3, meta.version)
            assertEquals(196L, meta.tensorCount)
            assertEquals("qwen2", meta.architecture)
            assertEquals("Qwen2.5-1.5B-Instruct", meta.modelName)
            assertEquals(32768, meta.contextLength)
            assertTrue(meta.chatTemplate?.contains("<|im_start|>") == true)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects non gguf magic header and unsupported versions`() {
        val tempDir = Files.createTempDirectory("gguf-invalid").toFile()
        try {
            val badMagic = File(tempDir, "bad_magic.gguf")
            badMagic.writeBytes(ByteArray(32) { 0x41 })
            assertTrue(GgufHeaderReader.readHeader(badMagic).isFailure)

            val badVersion = File(tempDir, "bad_ver.gguf")
            val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(0x46554747)
            buf.putInt(99) // Unsupported version
            buf.putLong(0L)
            buf.putLong(0L)
            badVersion.writeBytes(buf.array())
            assertTrue(GgufHeaderReader.readHeader(badVersion).isFailure)

            val truncated = File(tempDir, "tiny.gguf")
            truncated.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
            assertTrue(GgufHeaderReader.readHeader(truncated).isFailure)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `validateForLlamaCpp rejects part files zero tensors unsupported architecture and handles out of order kv`() {
        val tempDir = Files.createTempDirectory("gguf-validate").toFile()
        try {
            val partial = File(tempDir, "model.part").apply {
                writeBytes(buildSyntheticGguf())
            }
            assertTrue(GgufHeaderReader.validateForLlamaCpp(partial).isFailure)

            val zeroTensors = File(tempDir, "zero.gguf").apply {
                writeBytes(buildSyntheticGguf(tensorCount = 0L))
            }
            assertTrue(GgufHeaderReader.validateForLlamaCpp(zeroTensors).isFailure)

            val badArch = File(tempDir, "badarch.gguf").apply {
                writeBytes(buildSyntheticGguf(architecture = "mystery_arch"))
            }
            assertTrue(GgufHeaderReader.validateForLlamaCpp(badArch).isFailure)

            val outOfOrder = File(tempDir, "reordered.gguf").apply {
                writeBytes(buildOutOfOrderContextFirstGguf(architecture = "llama", contextLength = 8192))
            }
            val meta = GgufHeaderReader.validateForLlamaCpp(outOfOrder).getOrThrow()
            assertEquals("llama", meta.architecture)
            assertEquals(8192, meta.contextLength)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun buildOutOfOrderContextFirstGguf(architecture: String, contextLength: Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeIntLE(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeLongLE(v: Long) = out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun writeStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeLongLE(b.size.toLong())
            out.write(b)
        }
        writeIntLE(0x46554747)
        writeIntLE(3)
        writeLongLE(4L)
        writeLongLE(2L)
        // context_length emitted BEFORE general.architecture
        writeStr("$architecture.context_length")
        writeIntLE(4)
        writeIntLE(contextLength)
        writeStr("general.architecture")
        writeIntLE(8)
        writeStr(architecture)
        return out.toByteArray()
    }

    companion object {
        fun buildSyntheticGguf(
            version: Int = 3,
            tensorCount: Long = 10L,
            architecture: String = "qwen2",
            modelName: String = "TestModel",
            contextLength: Int = 4096,
            chatTemplate: String = "<|im_start|>{{prompt}}<|im_end|>",
        ): ByteArray {
            val out = ByteArrayOutputStream()
            fun writeIntLE(v: Int) {
                out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
            }
            fun writeLongLE(v: Long) {
                out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
            }
            fun writeStr(s: String) {
                val b = s.toByteArray(Charsets.UTF_8)
                writeLongLE(b.size.toLong())
                out.write(b)
            }

            // Header: magic "GGUF", version, tensor_count, kv_count
            writeIntLE(0x46554747)
            writeIntLE(version)
            writeLongLE(tensorCount)
            writeLongLE(4L)

            // KV 1: general.architecture (STRING = 8)
            writeStr("general.architecture")
            writeIntLE(8)
            writeStr(architecture)

            // KV 2: general.name (STRING = 8)
            writeStr("general.name")
            writeIntLE(8)
            writeStr(modelName)

            // KV 3: <arch>.context_length (UINT32 = 4)
            writeStr("$architecture.context_length")
            writeIntLE(4)
            writeIntLE(contextLength)

            // KV 4: tokenizer.chat_template (STRING = 8)
            writeStr("tokenizer.chat_template")
            writeIntLE(8)
            writeStr(chatTemplate)

            return out.toByteArray()
        }
    }
}
