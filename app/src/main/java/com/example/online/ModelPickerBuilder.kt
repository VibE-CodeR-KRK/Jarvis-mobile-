package com.example.online

import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import java.util.Locale

data class ModelPickerGroup(
    val id: String,
    val title: String,
    val isOffline: Boolean,
    val hasSavedKey: Boolean,
    val provider: AiProviderConfig? = null,
    val entries: List<ModelPickerEntry>,
)

/**
 * Pure-Kotlin builder for the grouped Select Model picker.
 * Groups installed offline local models first, followed by each configured online provider,
 * labeling use case, speed, offline/online status, key requirement, and web-search capability.
 */
object ModelPickerBuilder {

    fun buildLocalEntries(
        installedLocalModels: List<LocalModelSpec>,
        activeLocalModelId: String?,
        routeChatOnline: Boolean,
    ): List<ModelPickerEntry> = installedLocalModels.map { spec ->
        val speed = when {
            spec.estimatedRamGb <= 1.8f -> "Fast"
            spec.estimatedRamGb <= 3.0f -> "Medium"
            else -> "Slower"
        }
        val goodFor = when {
            spec.estimatedRamGb <= 1.8f -> "Quick Q&A & summaries"
            spec.estimatedRamGb <= 3.0f -> "General chat & reasoning"
            else -> "Deeper offline reasoning"
        }
        ModelPickerEntry(
            id = spec.id,
            displayName = JarvisSampleCatalog.friendlyNameFor(spec),
            providerId = "local",
            providerName = "Local (Offline)",
            isOffline = true,
            needsKey = false,
            speedTag = "$speed · ${String.format(Locale.US, "%.1f GB", spec.estimatedRamGb)} RAM",
            goodForTag = goodFor,
            isLoadedOrActive = !routeChatOnline && spec.id == activeLocalModelId,
            supportsWebSearch = false,
        )
    }

    fun buildOnlineEntries(
        provider: AiProviderConfig,
        activeProviderId: String,
        activeOnlineModel: String,
        routeChatOnline: Boolean,
    ): List<ModelPickerEntry> = provider.chatModels.map { modelName ->
        val lower = modelName.lowercase(Locale.US)
        val speed = when {
            "mini" in lower || "instant" in lower || "flash" in lower || "8b" in lower || "7b" in lower -> "Fast"
            "70b" in lower || "o3" in lower -> "Thoughtful"
            else -> "Balanced"
        }
        val goodFor = when {
            "o3" in lower || "70b" in lower -> "Complex reasoning & code"
            "mini" in lower || "flash" in lower || "instant" in lower -> "Everyday fast chat"
            else -> "General assistant tasks"
        }
        ModelPickerEntry(
            id = "${provider.id}::$modelName",
            displayName = modelName,
            providerId = provider.id,
            providerName = provider.name,
            isOffline = false,
            needsKey = true,
            speedTag = speed,
            goodForTag = goodFor,
            isLoadedOrActive = routeChatOnline &&
                provider.id == activeProviderId &&
                modelName == activeOnlineModel,
            supportsWebSearch = provider.supportsWebSearch,
        )
    }

    fun buildGroups(
        installedLocalModels: List<LocalModelSpec>,
        activeLocalModelId: String?,
        providers: List<AiProviderConfig>,
        activeProviderId: String,
        activeOnlineModel: String,
        routeChatOnline: Boolean,
    ): List<ModelPickerGroup> {
        val localGroup = ModelPickerGroup(
            id = "local",
            title = "Local Models (Offline · No key)",
            isOffline = true,
            hasSavedKey = true,
            provider = null,
            entries = buildLocalEntries(installedLocalModels, activeLocalModelId, routeChatOnline),
        )
        val onlineGroups = providers.map { provider ->
            ModelPickerGroup(
                id = provider.id,
                title = "${provider.name} (Online)",
                isOffline = false,
                hasSavedKey = provider.hasApiKey,
                provider = provider,
                entries = buildOnlineEntries(provider, activeProviderId, activeOnlineModel, routeChatOnline),
            )
        }
        return listOf(localGroup) + onlineGroups
    }

    fun formatEntryStatusLine(entry: ModelPickerEntry, hasSavedKey: Boolean): String {
        val modeLabel = if (entry.isOffline) {
            "Offline · No key"
        } else if (hasSavedKey) {
            "Online · Key ready"
        } else {
            "Online · Add key"
        }
        val searchTag = if (!entry.isOffline && entry.supportsWebSearch) " · Search" else ""
        return "${entry.speedTag} · $modeLabel$searchTag"
    }
}
