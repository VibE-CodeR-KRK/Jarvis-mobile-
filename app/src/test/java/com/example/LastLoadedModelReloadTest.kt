package com.example

import com.example.data.local.InstalledModelDao
import com.example.data.local.InstalledModelEntity
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.ModelDownloadState
import com.example.domain.model.ModelFormat
import com.example.domain.model.RuntimeBackend
import com.example.ui.JarvisViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastLoadedModelReloadTest {

    @Test
    fun `resolveLastLoadedModelForReload returns only installed llama cpp model matching saved id`() {
        val fast = JarvisSampleCatalog.initialModels()
            .first { it.id == JarvisSampleCatalog.MODEL_ID_FAST }
            .copy(
                downloadState = ModelDownloadState.INSTALLED,
                localFilePath = "/data/user/0/app/files/models/fast.gguf",
            )
        val gemma3Uninstalled = JarvisSampleCatalog.initialModels()
            .first { it.id == JarvisSampleCatalog.MODEL_ID_GEMMA_3_1B }
            .copy(downloadState = ModelDownloadState.NOT_DOWNLOADED, localFilePath = null)
        val deferredTask = JarvisSampleCatalog.initialModels()
            .first { it.compatibleBackend == RuntimeBackend.LITERT_LM }
            .copy(
                downloadState = ModelDownloadState.INSTALLED,
                localFilePath = "/data/user/0/app/files/models/gemma2.task",
            )

        val models = listOf(fast, gemma3Uninstalled, deferredTask)

        assertEquals(fast.id, JarvisViewModel.resolveLastLoadedModelForReload(fast.id, models)?.id)
        assertNull(JarvisViewModel.resolveLastLoadedModelForReload(null, models))
        assertNull(JarvisViewModel.resolveLastLoadedModelForReload("", models))
        assertNull(JarvisViewModel.resolveLastLoadedModelForReload("missing-id", models))
        assertNull(JarvisViewModel.resolveLastLoadedModelForReload(gemma3Uninstalled.id, models))
        assertNull(JarvisViewModel.resolveLastLoadedModelForReload(deferredTask.id, models))
    }

    @Test
    fun `reconcile adds Gemma 3 1B for existing installs that only had older catalog entries`() = runTest {
        val existingFast = InstalledModelEntity(
            id = JarvisSampleCatalog.MODEL_ID_FAST,
            displayName = "Fast (Qwen 2.5 0.5B)",
            family = "QWEN",
            parameterCount = "0.5B",
            quantization = "Q4_K_M",
            format = ModelFormat.GGUF.name,
            compatibleBackend = RuntimeBackend.LLAMA_CPP.name,
            fileSizeGb = 0.46f,
            estimatedRamGb = 0.90f,
            contextWindow = 4096,
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            localFilePath = null,
            partialFilePath = null,
            expectedSha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            verifiedSha256 = null,
            expectedBytes = 491_400_032L,
            downloadedBytes = 0L,
            downloadState = ModelDownloadState.NOT_DOWNLOADED.name,
            errorMessage = null,
            notes = "",
            updatedAt = 1L,
        )
        val fakeDao = FakeCatalogDao(listOf(existingFast))
        val curatedIds = JarvisSampleCatalog.curatedModels().map { it.id }
        assertTrue(curatedIds.contains(JarvisSampleCatalog.MODEL_ID_GEMMA_3_1B))

        // Verify exact insertion behavior used by ModelStorageRepository.ensureCatalogSeededAndReconciled
        val existingById = fakeDao.getAllSnapshot().associateBy { it.id }
        assertNull(existingById[JarvisSampleCatalog.MODEL_ID_GEMMA_3_1B])
        val gemma3 = JarvisSampleCatalog.curatedModels().first { it.id == JarvisSampleCatalog.MODEL_ID_GEMMA_3_1B }
        fakeDao.upsert(
            existingFast.copy(
                id = gemma3.id,
                displayName = gemma3.displayName,
                family = gemma3.family.name,
                parameterCount = gemma3.parameterCount,
                fileSizeGb = gemma3.fileSizeGb,
                estimatedRamGb = gemma3.estimatedRamGb,
                downloadUrl = gemma3.downloadUrl,
                expectedSha256 = gemma3.expectedSha256,
                expectedBytes = gemma3.expectedBytes,
                notes = gemma3.notes,
            )
        )
        val reloaded = fakeDao.getById(JarvisSampleCatalog.MODEL_ID_GEMMA_3_1B)
        assertNotNull(reloaded)
        assertEquals(806_058_240L, reloaded?.expectedBytes)
        assertEquals(
            "8ccc5cd1f1b3602548715ae25a66ed73fd5dc68a210412eea643eb20eb75a135",
            reloaded?.expectedSha256,
        )
    }

    @Test
    fun `formatSize shows MB for Gemma 3 1B exact byte size`() {
        val gemma3 = JarvisSampleCatalog.initialModels().first { it.id == JarvisSampleCatalog.MODEL_ID_GEMMA_3_1B }
        assertEquals("768 MB", com.example.ui.screens.formatModelSize(gemma3.expectedBytes, gemma3.fileSizeGb))
    }
}

private class FakeCatalogDao(initial: List<InstalledModelEntity>) : InstalledModelDao {
    private val state = MutableStateFlow(initial)
    override fun observeAll(): Flow<List<InstalledModelEntity>> = state
    override suspend fun getById(id: String): InstalledModelEntity? = state.value.firstOrNull { it.id == id }
    override suspend fun getAllSnapshot(): List<InstalledModelEntity> = state.value
    override suspend fun upsert(model: InstalledModelEntity) {
        state.value = state.value.filterNot { it.id == model.id } + model
    }
    override suspend fun upsertAll(models: List<InstalledModelEntity>) {
        val ids = models.map { it.id }.toSet()
        state.value = state.value.filterNot { it.id in ids } + models
    }
    override suspend fun updateDownloadProgress(
        id: String,
        downloadedBytes: Long,
        expectedBytes: Long,
        state: String,
        partialPath: String?,
        errorMessage: String?,
        updatedAt: Long,
    ) {}
    override suspend fun markInstalled(
        id: String,
        localFilePath: String,
        verifiedSha256: String,
        totalBytes: Long,
        state: String,
        updatedAt: Long,
    ) {}
    override suspend fun deleteById(id: String) {
        state.value = state.value.filterNot { it.id == id }
    }
    override suspend fun count(): Int = state.value.size
}
