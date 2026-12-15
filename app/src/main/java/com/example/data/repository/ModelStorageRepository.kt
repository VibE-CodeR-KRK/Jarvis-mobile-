package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import com.example.data.download.DownloadOutcome
import com.example.data.download.ModelDownloadService
import com.example.data.download.ResumableModelDownloader
import com.example.data.local.InstalledModelDao
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.ModelDownloadState
import com.example.domain.model.ModelFamily
import com.example.domain.model.ModelFormat
import com.example.domain.model.QuantizationLevel
import com.example.domain.model.RuntimeBackend
import com.example.runtime.SystemTelemetryReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

import android.app.ForegroundServiceStartNotAllowedException
import android.os.Build

sealed interface DownloadPreflightResult {
    data object Ready : DownloadPreflightResult
    data class BlockedOfflineMode(val reason: String) : DownloadPreflightResult
    data class InsufficientStorage(val requiredBytes: Long, val availableBytes: Long) : DownloadPreflightResult
    data class InvalidMetadata(val reason: String) : DownloadPreflightResult
    data class ServiceStartFailed(val reason: String) : DownloadPreflightResult
}

class ModelStorageRepository(
    private val context: Context,
    private val installedModelDao: InstalledModelDao,
    private val telemetryProvider: SystemTelemetryReader,
    private val downloader: ResumableModelDownloader = ResumableModelDownloader(),
) {

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    private val activeDownloadTokens = ConcurrentHashMap<String, Long>()
    private val nextDownloadToken = AtomicLong(0L)

    val models: Flow<List<LocalModelSpec>> = installedModelDao.observeAll().map { entities ->
        entities.map { it.toDomain() }
    }

    suspend fun ensureCatalogSeededAndReconciled() = withContext(Dispatchers.IO) {
        modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".import.part", ignoreCase = true) }
            ?.forEach { runCatching { it.delete() } }

        if (installedModelDao.count() == 0) {
            val now = System.currentTimeMillis()
            installedModelDao.upsertAll(
                JarvisSampleCatalog.initialModels().map { it.toEntity(now) }
            )
        } else {
            val current = installedModelDao.getAllSnapshot()
            val byId = current.associateBy { it.id }
            val now = System.currentTimeMillis()
            // Ensure new curated models exist and unstarted curated entries pick up verified metadata
            JarvisSampleCatalog.curatedModels().forEach { curated ->
                val existing = byId[curated.id]
                if (existing == null) {
                    installedModelDao.upsert(curated.toEntity(now))
                } else if (existing.downloadState == ModelDownloadState.NOT_DOWNLOADED.name &&
                    (existing.downloadUrl != curated.downloadUrl || existing.expectedSha256 != curated.expectedSha256 || existing.expectedBytes != curated.expectedBytes)
                ) {
                    installedModelDao.upsert(
                        existing.copy(
                            displayName = curated.displayName,
                            fileSizeGb = curated.fileSizeGb,
                            estimatedRamGb = curated.estimatedRamGb,
                            downloadUrl = curated.downloadUrl,
                            expectedSha256 = curated.expectedSha256,
                            expectedBytes = curated.expectedBytes,
                            notes = curated.notes,
                            updatedAt = now,
                        )
                    )
                }
            }
            current.forEach { entity ->
                if (entity.downloadState == ModelDownloadState.INSTALLED.name) {
                    val path = entity.localFilePath
                    val file = path?.let { File(it) }
                    val validSize = file != null && (entity.expectedBytes <= 0L || file.length() == entity.expectedBytes)
                    val validGguf = file != null && (
                        entity.format != ModelFormat.GGUF.name ||
                            com.example.runtime.GgufHeaderReader.validateForLlamaCpp(file).isSuccess
                        )
                    if (path.isNullOrBlank() || path.endsWith(".part", ignoreCase = true) ||
                        file == null || !file.exists() || !validSize || !validGguf
                    ) {
                        installedModelDao.updateDownloadProgress(
                            id = entity.id,
                            downloadedBytes = 0L,
                            expectedBytes = entity.expectedBytes,
                            state = ModelDownloadState.NOT_DOWNLOADED.name,
                            partialPath = null,
                            errorMessage = "Installed model file needs to be downloaded or imported again.",
                            updatedAt = now,
                        )
                    }
                } else if (entity.downloadState == ModelDownloadState.DOWNLOADING.name ||
                    entity.downloadState == ModelDownloadState.VERIFYING_SHA256.name ||
                    entity.downloadState == ModelDownloadState.QUEUED.name
                ) {
                    val fallbackPartial = runCatching { confinedModelFile("${sanitizeModelId(entity.id)}.part") }.getOrNull()
                    val resolvedPartial = entity.partialFilePath?.let(::File)?.takeIf(File::exists)
                        ?: fallbackPartial?.takeIf(File::exists)
                    val partialBytes = resolvedPartial?.length() ?: 0L
                    installedModelDao.updateDownloadProgress(
                        id = entity.id,
                        downloadedBytes = partialBytes,
                        expectedBytes = entity.expectedBytes,
                        state = ModelDownloadState.CANCELLED.name,
                        partialPath = resolvedPartial?.absolutePath ?: fallbackPartial?.absolutePath,
                        errorMessage = "Download paused. Tap Resume to pick up where you left off.",
                        updatedAt = now,
                    )
                }
            }
        }
    }

    suspend fun configureVerifiedSourceAndStartDownload(
        modelId: String,
        downloadUrl: String,
        expectedSha256: String,
        expectedBytes: Long,
        offlineOnly: Boolean,
    ): DownloadPreflightResult {
        val existing = installedModelDao.getById(modelId)
            ?: return DownloadPreflightResult.InvalidMetadata("Unknown model id: $modelId")

        val updated = existing.copy(
            downloadUrl = downloadUrl.trim(),
            expectedSha256 = expectedSha256.trim().lowercase(),
            expectedBytes = expectedBytes.coerceAtLeast(0L),
            updatedAt = System.currentTimeMillis(),
        )
        val preflight = checkPreflight(updated.toDomain(), offlineOnly)
        if (preflight != DownloadPreflightResult.Ready) return preflight
        installedModelDao.upsert(updated)
        return startDownload(updated.toDomain(), offlineOnly)
    }

    suspend fun registerCustomDownloadAndStart(
        displayName: String,
        quantization: QuantizationLevel,
        estimatedRamGb: Float,
        contextWindow: Int,
        downloadUrl: String,
        expectedSha256: String,
        expectedBytes: Long,
        offlineOnly: Boolean,
    ): DownloadPreflightResult {
        val id = "custom-${UUID.randomUUID().toString().take(8)}"
        val entity = InstalledModelEntity(
            id = id,
            displayName = displayName.trim().ifBlank { "Custom GGUF Model" },
            family = ModelFamily.QWEN.name,
            parameterCount = "Custom",
            quantization = quantization.name,
            format = ModelFormat.GGUF.name,
            compatibleBackend = RuntimeBackend.LLAMA_CPP.name,
            fileSizeGb = if (expectedBytes > 0L) expectedBytes / (1024f * 1024f * 1024f) else estimatedRamGb,
            estimatedRamGb = estimatedRamGb,
            contextWindow = contextWindow,
            downloadUrl = downloadUrl.trim(),
            localFilePath = null,
            partialFilePath = null,
            expectedSha256 = expectedSha256.trim().lowercase(),
            verifiedSha256 = null,
            expectedBytes = expectedBytes.coerceAtLeast(0L),
            downloadedBytes = 0L,
            downloadState = ModelDownloadState.NOT_DOWNLOADED.name,
            errorMessage = null,
            notes = "User-configured GGUF model stored in app-private storage.",
            updatedAt = System.currentTimeMillis(),
        )
        val preflight = checkPreflight(entity.toDomain(), offlineOnly)
        if (preflight != DownloadPreflightResult.Ready) return preflight
        installedModelDao.upsert(entity)
        return startDownload(entity.toDomain(), offlineOnly)
    }

    suspend fun startDownload(spec: LocalModelSpec, offlineOnly: Boolean): DownloadPreflightResult {
        val preflight = checkPreflight(spec, offlineOnly)
        if (preflight != DownloadPreflightResult.Ready) return preflight

        val safeId = sanitizeModelId(spec.id)
        val partialFile = confinedModelFile("$safeId.part")
        val existingPartialBytes = if (partialFile.exists()) partialFile.length() else 0L
        installedModelDao.updateDownloadProgress(
            id = spec.id,
            downloadedBytes = existingPartialBytes,
            expectedBytes = spec.expectedBytes,
            state = ModelDownloadState.QUEUED.name,
            partialPath = partialFile.absolutePath,
            errorMessage = null,
            updatedAt = System.currentTimeMillis(),
        )
        val failureReason: String? = try {
            ContextCompat.startForegroundService(context, ModelDownloadService.startIntent(context, spec.id))
            null
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                "Android blocked starting the foreground download service from the background. Keep PALM open and retry."
            } else if (e is IllegalStateException) {
                e.message ?: "Unable to start download foreground service in the current app state."
            } else {
                throw e
            }
        }
        if (failureReason != null) {
            installedModelDao.updateDownloadProgress(
                id = spec.id,
                downloadedBytes = existingPartialBytes,
                expectedBytes = spec.expectedBytes,
                state = ModelDownloadState.FAILED.name,
                partialPath = if (partialFile.exists()) partialFile.absolutePath else null,
                errorMessage = failureReason,
                updatedAt = System.currentTimeMillis(),
            )
            return DownloadPreflightResult.ServiceStartFailed(failureReason)
        }
        return DownloadPreflightResult.Ready
    }

    fun checkPreflight(spec: LocalModelSpec, offlineOnly: Boolean): DownloadPreflightResult {
        if (offlineOnly) {
            return DownloadPreflightResult.BlockedOfflineMode(
                "Offline mode is on. Allow this download or import a local file in Settings > Advanced."
            )
        }
        if (spec.downloadUrl.trim().toHttpUrlOrNull()?.isHttps != true) {
            return DownloadPreflightResult.InvalidMetadata(
                "A secure HTTPS download address is required. Check the address and try again."
            )
        }
        val sha = spec.expectedSha256.trim().lowercase()
        if (sha.length != 64 || !sha.all { it in '0'..'9' || it in 'a'..'f' }) {
            return DownloadPreflightResult.InvalidMetadata(
                "A valid 64-character file checksum is required before downloading."
            )
        }
        val requiredBytes = (if (spec.expectedBytes > 0L) spec.expectedBytes else (spec.fileSizeGb * 1024f * 1024f * 1024f).toLong())
        val safetyMarginBytes = JarvisSampleCatalog.MIN_FREE_STORAGE_MARGIN_BYTES
        val availableBytes = telemetryProvider.readFreeStorageBytes()
        if (availableBytes > 0L && availableBytes < requiredBytes + safetyMarginBytes) {
            return DownloadPreflightResult.InsufficientStorage(
                requiredBytes = requiredBytes + safetyMarginBytes,
                availableBytes = availableBytes,
            )
        }
        return DownloadPreflightResult.Ready
    }

    suspend fun executeForegroundDownload(
        modelId: String,
        onNotifyProgress: (text: String, progressPct: Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val entity = installedModelDao.getById(modelId) ?: return@withContext
        val safeId = sanitizeModelId(entity.id)
        val partialFile = confinedModelFile("$safeId.part")
        val format = runCatching { ModelFormat.valueOf(entity.format) }.getOrElse { err ->
            installedModelDao.updateDownloadProgress(
                id = entity.id,
                downloadedBytes = if (partialFile.exists()) partialFile.length() else 0L,
                expectedBytes = entity.expectedBytes,
                state = ModelDownloadState.FAILED.name,
                partialPath = if (partialFile.exists()) partialFile.absolutePath else null,
                errorMessage = "Unsupported or corrupted model format '${entity.format}': ${err.message ?: "invalid format"}",
                updatedAt = System.currentTimeMillis(),
            )
            return@withContext
        }
        val destFile = confinedModelFile("$safeId${format.extension}")

        val token = nextDownloadToken.incrementAndGet()
        activeDownloadTokens[entity.id] = token

        installedModelDao.updateDownloadProgress(
            id = entity.id,
            downloadedBytes = if (partialFile.exists()) partialFile.length() else 0L,
            expectedBytes = entity.expectedBytes,
            state = ModelDownloadState.DOWNLOADING.name,
            partialPath = partialFile.absolutePath,
            errorMessage = null,
            updatedAt = System.currentTimeMillis(),
        )

        try {
            val outcome = downloader.downloadAndVerify(
                url = entity.downloadUrl,
                partialFile = partialFile,
                destinationFile = destFile,
                expectedSha256 = entity.expectedSha256,
                expectedBytesHint = entity.expectedBytes,
                requireGgufMagic = entity.format == ModelFormat.GGUF.name,
                onProgress = { downloaded, total ->
                    val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                    installedModelDao.updateDownloadProgress(
                        id = entity.id,
                        downloadedBytes = downloaded,
                        expectedBytes = total,
                        state = ModelDownloadState.DOWNLOADING.name,
                        partialPath = partialFile.absolutePath,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis(),
                    )
                    onNotifyProgress("${JarvisSampleCatalog.friendlyNameFor(entity.toDomain())} ($pct%)", pct)
                },
            )

            when (outcome) {
                is DownloadOutcome.Verified -> {
                    installedModelDao.markInstalled(
                        id = entity.id,
                        localFilePath = outcome.finalFile.absolutePath,
                        verifiedSha256 = outcome.sha256Hex,
                        totalBytes = outcome.totalBytes,
                        state = ModelDownloadState.INSTALLED.name,
                        updatedAt = System.currentTimeMillis(),
                    )
                }

                is DownloadOutcome.Failed -> {
                    installedModelDao.updateDownloadProgress(
                        id = entity.id,
                        downloadedBytes = if (partialFile.exists()) partialFile.length() else 0L,
                        expectedBytes = entity.expectedBytes,
                        state = ModelDownloadState.FAILED.name,
                        partialPath = if (partialFile.exists()) partialFile.absolutePath else null,
                        errorMessage = outcome.reason,
                        updatedAt = System.currentTimeMillis(),
                    )
                }

                DownloadOutcome.Cancelled -> markCancelledIfCurrent(entity.id, token)
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            withContext(NonCancellable) {
                markCancelledIfCurrent(entity.id, token)
            }
        } catch (e: Exception) {
            installedModelDao.updateDownloadProgress(
                id = entity.id,
                downloadedBytes = if (partialFile.exists()) partialFile.length() else 0L,
                expectedBytes = entity.expectedBytes,
                state = ModelDownloadState.FAILED.name,
                partialPath = if (partialFile.exists()) partialFile.absolutePath else null,
                errorMessage = e.message ?: "Download failed. Check your connection and try again.",
                updatedAt = System.currentTimeMillis(),
            )
        } finally {
            activeDownloadTokens.remove(entity.id, token)
        }
    }

    private suspend fun markCancelledIfCurrent(modelId: String, token: Long) {
        if (activeDownloadTokens[modelId] != token) return
        markCancelled(modelId)
    }

    suspend fun markCancelled(modelId: String) = withContext(NonCancellable) {
        val entity = installedModelDao.getById(modelId) ?: return@withContext
        if (entity.downloadState == ModelDownloadState.INSTALLED.name) return@withContext
        val fallbackPartial = runCatching { confinedModelFile("${sanitizeModelId(modelId)}.part") }.getOrNull()
        val resolvedPartial = entity.partialFilePath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf(File::exists)
            ?: fallbackPartial?.takeIf(File::exists)
        val partialBytes = resolvedPartial?.length() ?: 0L
        installedModelDao.updateDownloadProgress(
            id = modelId,
            downloadedBytes = partialBytes,
            expectedBytes = entity.expectedBytes,
            state = ModelDownloadState.CANCELLED.name,
            partialPath = resolvedPartial?.absolutePath ?: fallbackPartial?.absolutePath,
            errorMessage = "Download paused. Tap Resume to pick up where you left off.",
            updatedAt = System.currentTimeMillis(),
        )
    }

    fun requestCancelDownload(modelId: String): Boolean {
        return runCatching {
            context.startService(ModelDownloadService.cancelIntent(context, modelId))
            true
        }.getOrDefault(false)
    }

    fun cancelAllActiveDownloads(): Boolean {
        return runCatching {
            context.startService(ModelDownloadService.cancelAllIntent(context))
            true
        }.getOrDefault(false)
    }

    /**
     * Imports a user-selected local .gguf file via SAF (OpenDocument) into app-private storage,
     * validates storage headroom, GGUF header/architecture compatibility, and computes SHA-256
     * before promoting from a staging .part file to final .gguf.
     */
    suspend fun importLocalGgufFile(uri: Uri): Result<LocalModelSpec> = withContext(Dispatchers.IO) {
        runCatching {
            val metadata = resolveDisplayNameAndSize(uri)
            val fileName = metadata.first ?: "imported_model.gguf"
            val declaredSize = metadata.second
            require(fileName.endsWith(".gguf", ignoreCase = true)) {
                "Only .gguf model files are supported for llama.cpp local import."
            }

            if (declaredSize > 0L) {
                val safetyMarginBytes = 1_073_741_824L
                val availableBytes = telemetryProvider.readFreeStorageBytes()
                require(availableBytes <= 0L || availableBytes >= declaredSize + safetyMarginBytes) {
                    "Insufficient storage to import ${fileName}: need at least 1 GB free margin beyond model size."
                }
            }

            val id = "local-${UUID.randomUUID().toString().take(8)}"
            val stagingFile = confinedModelFile("$id.import.part")
            val destFile = confinedModelFile("$id.gguf")

            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(stagingFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                        output.flush()
                    }
                } ?: error("Unable to open selected file URI.")

                require(stagingFile.length() >= 24L) {
                    "Selected file is empty or truncated."
                }
                if (declaredSize > 0L) {
                    require(stagingFile.length() == declaredSize) {
                        "Copied byte count (${stagingFile.length()}) did not match source size ($declaredSize)."
                    }
                }

                // Validate GGUF header & supported llama.cpp architecture before promoting out of staging
                val ggufMeta = com.example.runtime.GgufHeaderReader.validateForLlamaCpp(
                    file = stagingFile,
                    allowStagingFile = true,
                ).getOrThrow()

                val sha256 = ResumableModelDownloader.computeSha256(stagingFile)
                val totalBytes = stagingFile.length()
                if (destFile.exists()) destFile.delete()
                if (!stagingFile.renameTo(destFile)) {
                    stagingFile.copyTo(destFile, overwrite = true)
                    stagingFile.delete()
                }

                val fileSizeGb = totalBytes / (1024f * 1024f * 1024f)
                val estimatedRamGb = (fileSizeGb * 1.25f).coerceAtLeast(0.5f)
                val resolvedFamily = mapArchitectureToFamily(ggufMeta.architecture)
                val resolvedCtx = ggufMeta.contextLength?.coerceIn(512, 32768) ?: 4096

                val entity = InstalledModelEntity(
                    id = id,
                    displayName = ggufMeta.modelName?.takeIf { it.isNotBlank() } ?: fileName.removeSuffix(".gguf"),
                    family = resolvedFamily.name,
                    parameterCount = ggufMeta.architecture?.uppercase() ?: "GGUF",
                    quantization = QuantizationLevel.Q4_K_M.name,
                    format = ModelFormat.GGUF.name,
                    compatibleBackend = RuntimeBackend.LLAMA_CPP.name,
                    fileSizeGb = fileSizeGb,
                    estimatedRamGb = estimatedRamGb,
                    contextWindow = resolvedCtx,
                    downloadUrl = "",
                    localFilePath = destFile.absolutePath,
                    partialFilePath = null,
                    expectedSha256 = sha256,
                    verifiedSha256 = sha256,
                    expectedBytes = totalBytes,
                    downloadedBytes = totalBytes,
                    downloadState = ModelDownloadState.INSTALLED.name,
                    errorMessage = null,
                    notes = "Imported via SAF · arch=${ggufMeta.architecture} · ctx=$resolvedCtx",
                    updatedAt = System.currentTimeMillis(),
                )
                installedModelDao.upsert(entity)
                entity.toDomain()
            } catch (t: Throwable) {
                stagingFile.delete()
                destFile.delete()
                throw t
            }
        }
    }

    suspend fun deleteInstalledModelFiles(modelId: String) = withContext(Dispatchers.IO) {
        val entity = installedModelDao.getById(modelId) ?: return@withContext
        entity.localFilePath?.let { File(it).takeIf(File::exists)?.delete() }
        entity.partialFilePath?.let { File(it).takeIf(File::exists)?.delete() }
        if (modelId.startsWith("custom-") || modelId.startsWith("local-")) {
            installedModelDao.deleteById(modelId)
        } else {
            installedModelDao.updateDownloadProgress(
                id = modelId,
                downloadedBytes = 0L,
                expectedBytes = entity.expectedBytes,
                state = ModelDownloadState.NOT_DOWNLOADED.name,
                partialPath = null,
                errorMessage = null,
                updatedAt = System.currentTimeMillis(),
            )
        }
    }

    private fun sanitizeModelId(modelId: String): String {
        val cleaned = modelId.trim()
        require(cleaned.isNotEmpty() && cleaned.matches(Regex("^[a-zA-Z0-9._-]+$"))) {
            "Invalid model identifier: $modelId"
        }
        return cleaned
    }

    private fun confinedModelFile(filename: String): File {
        val baseDir = modelsDir.canonicalFile
        val target = File(baseDir, filename).canonicalFile
        require(target.path.startsWith(baseDir.path + File.separator)) {
            "Path escapes app-private models directory."
        }
        return target
    }

    private fun mapArchitectureToFamily(arch: String?): ModelFamily {
        val lower = arch?.lowercase().orEmpty()
        return when {
            lower.startsWith("phi") -> ModelFamily.PHI
            lower.startsWith("gemma") -> ModelFamily.GEMMA
            else -> ModelFamily.QWEN
        }
    }

    private fun resolveDisplayNameAndSize(uri: Uri): Pair<String?, Long> {
        return context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                name to size
            } else {
                null to -1L
            }
        } ?: (null to -1L)
    }

    data class ImportedMmproj(
        val filePath: String,
        val displayName: String,
        val architecture: String?,
        val bytes: Long,
    )

    suspend fun importMmprojFromUri(uri: Uri): Result<ImportedMmproj> = withContext(Dispatchers.IO) {
        runCatching {
            val (rawName, reportedSize) = resolveDisplayNameAndSize(uri)
            val safeName = rawName?.substringAfterLast('/')?.substringAfterLast('\\')
                ?.replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
                ?.trim()
                ?.take(80)
                ?.ifBlank { "mmproj.gguf" }
                ?: "mmproj.gguf"
            require(safeName.endsWith(".gguf", ignoreCase = true)) {
                "Select a .gguf multimodal projector (mmproj) file."
            }

            val freeBytes = telemetryProvider.readFreeStorageBytes()
            if (reportedSize > 0L && freeBytes > 0L &&
                freeBytes < reportedSize + JarvisSampleCatalog.MIN_FREE_STORAGE_MARGIN_BYTES
            ) {
                throw IllegalStateException("Not enough free storage (keeps a 1 GB safety margin).")
            }

            val mmprojDir = File(modelsDir, "mmproj").apply { mkdirs() }
            val stagingFile = File(mmprojDir, "mmproj-${UUID.randomUUID().toString().take(8)}.import.part")
            val finalFile = File(mmprojDir, "active-mmproj.gguf")
            var totalBytes = 0L

            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalArgumentException("Could not open the selected mmproj file.")
                input.use { src ->
                    FileOutputStream(stagingFile).use { dst ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = src.read(buf)
                            if (read <= 0) break
                            totalBytes += read
                            dst.write(buf, 0, read)
                        }
                        dst.flush()
                    }
                }
                val meta = com.example.runtime.GgufHeaderReader.validateMmprojForMtmd(
                    stagingFile,
                    allowStagingFile = true,
                ).getOrThrow()

                // Remove any older projector only after the new file passes validation.
                if (finalFile.exists()) finalFile.delete()
                check(stagingFile.renameTo(finalFile)) {
                    "Could not move vision add-on into app-private storage."
                }
                ImportedMmproj(
                    filePath = finalFile.absolutePath,
                    displayName = safeName,
                    architecture = meta.architecture,
                    bytes = totalBytes,
                )
            } catch (t: Throwable) {
                stagingFile.delete()
                throw t
            }
        }
    }

    suspend fun deleteMmprojFile(path: String?) = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext
        runCatching {
            val allowedRoot = File(modelsDir, "mmproj").canonicalPath
            val file = File(path)
            if (file.exists() && file.canonicalPath.startsWith(allowedRoot)) {
                file.delete()
            }
        }
    }
}

private fun InstalledModelEntity.toDomain(): LocalModelSpec {
    val meta = JarvisSampleCatalog.metadataFor(id)
    val inferredArch = meta?.architecture ?: if (parameterCount.isNotBlank() && parameterCount != "Custom") {
        parameterCount.lowercase()
    } else {
        "gguf"
    }
    return LocalModelSpec(
        id = id,
        displayName = displayName,
        family = runCatching { ModelFamily.valueOf(family) }.getOrDefault(ModelFamily.QWEN),
        parameterCount = parameterCount,
        quantization = runCatching { QuantizationLevel.valueOf(quantization) }.getOrDefault(QuantizationLevel.Q4_K_M),
        format = runCatching { ModelFormat.valueOf(format) }.getOrDefault(ModelFormat.GGUF),
        compatibleBackend = runCatching { RuntimeBackend.valueOf(compatibleBackend) }.getOrDefault(RuntimeBackend.LLAMA_CPP),
        fileSizeGb = fileSizeGb,
        estimatedRamGb = estimatedRamGb,
        contextWindow = contextWindow,
        tpsEstimateNote = "Measured on-device during inference",
        downloadState = runCatching { ModelDownloadState.valueOf(downloadState) }.getOrDefault(ModelDownloadState.NOT_DOWNLOADED),
        isLoaded = false,
        downloadUrl = downloadUrl,
        expectedSha256 = verifiedSha256 ?: expectedSha256,
        expectedBytes = expectedBytes,
        downloadedBytes = downloadedBytes,
        localFilePath = localFilePath,
        errorMessage = errorMessage,
        notes = notes,
        architecture = inferredArch,
        license = meta?.license ?: "User-supplied",
        modelCardUrl = meta?.modelCardUrl.orEmpty(),
        compatibilitySummary = meta?.compatibilitySummary ?: "Validate physical RAM headroom before loading.",
    )
}

private fun LocalModelSpec.toEntity(now: Long): InstalledModelEntity = InstalledModelEntity(
    id = id,
    displayName = displayName,
    family = family.name,
    parameterCount = parameterCount,
    quantization = quantization.name,
    format = format.name,
    compatibleBackend = compatibleBackend.name,
    fileSizeGb = fileSizeGb,
    estimatedRamGb = estimatedRamGb,
    contextWindow = contextWindow,
    downloadUrl = downloadUrl,
    localFilePath = localFilePath,
    partialFilePath = null,
    expectedSha256 = expectedSha256,
    verifiedSha256 = null,
    expectedBytes = expectedBytes,
    downloadedBytes = downloadedBytes,
    downloadState = downloadState.name,
    errorMessage = errorMessage,
    notes = notes,
    updatedAt = now,
)
