package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.repository.JarvisSampleCatalog
import com.example.domain.model.LocalModelSpec
import com.example.domain.model.PersonaCatalog
import com.example.online.AiProviderConfig
import com.example.online.ImageProviderConfig
import com.example.online.ModelPickerEntry
import com.example.online.OnlineProviderCatalog
import java.util.Locale
import java.util.UUID

@Composable
fun ModelPickerDialog(
    installedLocalModels: List<LocalModelSpec>,
    activeLocalModelId: String?,
    providers: List<AiProviderConfig>,
    activeProviderId: String,
    activeOnlineModel: String,
    routeChatOnline: Boolean,
    onSelectModel: (ModelPickerEntry) -> Unit,
    onEditProvider: (AiProviderConfig) -> Unit,
    onAddProvider: () -> Unit,
    onManageLocalModels: () -> Unit,
    onDismiss: () -> Unit,
) {
    val localEntries = remember(installedLocalModels, activeLocalModelId, routeChatOnline) {
        installedLocalModels.map { spec ->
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
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Select Model")
                TextButton(
                    onClick = onAddProvider,
                    modifier = Modifier.testTag("model_picker_add_provider"),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Provider")
                }
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "header_local") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Local Models (Offline · No key)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (localEntries.isEmpty()) {
                    item(key = "local_empty") {
                        Text(
                            text = "No local models downloaded yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                } else {
                    items(localEntries, key = { "local_${it.id}" }) { entry ->
                        ModelPickerRow(
                            entry = entry,
                            hasSavedKey = true,
                            onClick = { onSelectModel(entry) },
                            modifier = Modifier.testTag("chat_model_option_${entry.id}"),
                        )
                    }
                }

                providers.forEach { provider ->
                    item(key = "header_${provider.id}") {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Cloud,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Column {
                                    Text(
                                        text = "${provider.name} (Online)",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                    Text(
                                        text = if (provider.hasApiKey) "Key saved in Keystore" else "Needs API key",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onEditProvider(provider) },
                                modifier = Modifier.testTag("model_picker_edit_${provider.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Configure ${provider.name}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    val onlineEntries = provider.chatModels.map { modelName ->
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

                    items(onlineEntries, key = { it.id }) { entry ->
                        ModelPickerRow(
                            entry = entry,
                            hasSavedKey = provider.hasApiKey,
                            onClick = {
                                if (provider.hasApiKey) {
                                    onSelectModel(entry)
                                } else {
                                    onEditProvider(provider)
                                }
                            },
                            modifier = Modifier.testTag("chat_model_option_${entry.id}"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onManageLocalModels,
                modifier = Modifier.testTag("chat_model_picker_manage"),
            ) {
                Text("Manage local")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun ModelPickerRow(
    entry: ModelPickerEntry,
    hasSavedKey: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (entry.isLoadedOrActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val borderColor = if (entry.isLoadedOrActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.displayName,
                style = MaterialTheme.typography.bodyMedium,
                color = if (entry.isLoadedOrActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = entry.goodForTag,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val modeLabel = if (entry.isOffline) "Offline · No key" else if (hasSavedKey) "Online · Key ready" else "Online · Add key"
            val searchTag = if (!entry.isOffline && entry.supportsWebSearch) " · Search" else ""
            Text(
                text = "${entry.speedTag} · $modeLabel$searchTag",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (entry.isLoadedOrActive) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = "Active model",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun ProviderEditorDialog(
    initialProvider: AiProviderConfig?,
    maskedExistingKey: String?,
    onSave: (AiProviderConfig, apiKey: String?) -> Unit,
    onDeleteKey: (providerId: String) -> Unit,
    onRemoveProvider: (providerId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val isNew = initialProvider == null
    val isCustom = initialProvider != null &&
        OnlineProviderCatalog.DEFAULT_PROVIDERS.none { it.id == initialProvider.id }

    var name by remember(initialProvider?.id) { mutableStateOf(initialProvider?.name.orEmpty()) }
    var baseUrl by remember(initialProvider?.id) { mutableStateOf(initialProvider?.baseUrl ?: "https://") }
    var modelsText by remember(initialProvider?.id) {
        mutableStateOf(initialProvider?.chatModels?.joinToString(", ").orEmpty())
    }
    var defaultModel by remember(initialProvider?.id) { mutableStateOf(initialProvider?.defaultChatModel.orEmpty()) }
    var supportsWebSearch by remember(initialProvider?.id) { mutableStateOf(initialProvider?.supportsWebSearch ?: true) }
    var apiKeyInput by remember(initialProvider?.id) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(if (isNew) "Add AI Provider" else "Configure ${initialProvider.name}") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Provider name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_editor_name"),
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("HTTPS base URL (OpenAI-compatible)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_editor_url"),
                )
                OutlinedTextField(
                    value = modelsText,
                    onValueChange = { modelsText = it },
                    label = { Text("Models (comma-separated)") },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_editor_models"),
                )
                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = { defaultModel = it },
                    label = { Text("Default model") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_editor_default_model"),
                )
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = {
                        Text(
                            if (!maskedExistingKey.isNullOrBlank()) {
                                "API key (saved: $maskedExistingKey)"
                            } else {
                                "API key (encrypted in Keystore)"
                            }
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("provider_editor_key"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { supportsWebSearch = !supportsWebSearch },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Supports web search", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Allow PALM to attach live search results when using this provider.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = supportsWebSearch,
                        onCheckedChange = { supportsWebSearch = it },
                        modifier = Modifier.testTag("provider_editor_web_search_switch"),
                    )
                }
                Text(
                    text = "Keys are encrypted with Android Keystore and never shown in full or logged.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!isNew && (initialProvider.hasApiKey || isCustom)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (initialProvider.hasApiKey) {
                            OutlinedButton(
                                onClick = {
                                    onDeleteKey(initialProvider.id)
                                    onDismiss()
                                },
                                modifier = Modifier.testTag("provider_editor_delete_key"),
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete key")
                            }
                        }
                        if (isCustom) {
                            OutlinedButton(
                                onClick = {
                                    onRemoveProvider(initialProvider.id)
                                    onDismiss()
                                },
                                modifier = Modifier.testTag("provider_editor_remove"),
                            ) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && baseUrl.startsWith("https://"),
                onClick = {
                    val models = modelsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    val resolvedDefault = defaultModel.trim().ifBlank { models.firstOrNull() ?: "gpt-4o-mini" }
                    val cfg = AiProviderConfig(
                        id = initialProvider?.id ?: "provider_custom_${UUID.randomUUID().toString().take(8)}",
                        name = name.trim(),
                        baseUrl = baseUrl.trim(),
                        chatModels = if (models.isEmpty()) listOf(resolvedDefault) else models,
                        defaultChatModel = resolvedDefault,
                        isEnabled = true,
                        supportsWebSearch = supportsWebSearch,
                    )
                    onSave(cfg, apiKeyInput.takeIf { it.isNotBlank() })
                    onDismiss()
                },
                modifier = Modifier.testTag("provider_editor_save"),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
fun GenerateImageDialog(
    imageProviderConfig: ImageProviderConfig,
    maskedExistingKey: String?,
    imagePromptInput: String,
    isGenerating: Boolean,
    onPromptChange: (String) -> Unit,
    onSaveImageProvider: (baseUrl: String, model: String, apiKey: String?) -> Unit,
    onGenerate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showConfig by remember { mutableStateOf(!imageProviderConfig.hasApiKey) }
    var baseUrl by remember(imageProviderConfig.baseUrl) { mutableStateOf(imageProviderConfig.baseUrl) }
    var model by remember(imageProviderConfig.model) { mutableStateOf(imageProviderConfig.model) }
    var apiKeyInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Generate image online")
                IconButton(
                    onClick = { showConfig = !showConfig },
                    modifier = Modifier.testTag("chat_generate_image_settings_toggle"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = "Configure image provider",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Only the prompt below is sent over HTTPS to ${imageProviderConfig.model}. Uses its own provider URL, model, and Keystore API key, separate from chat. Saved memories and files are never sent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (showConfig) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Image provider HTTPS URL") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_image_provider_url"),
                    )
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("Image model") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_image_provider_model"),
                    )
                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = {
                            Text(
                                if (!maskedExistingKey.isNullOrBlank()) {
                                    "Image API key (saved: $maskedExistingKey)"
                                } else {
                                    "Image API key (encrypted)"
                                }
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_image_provider_key"),
                    )
                    OutlinedButton(
                        enabled = baseUrl.startsWith("https://") && model.isNotBlank(),
                        onClick = {
                            onSaveImageProvider(baseUrl, model, apiKeyInput.takeIf { it.isNotBlank() })
                            apiKeyInput = ""
                            showConfig = false
                        },
                        modifier = Modifier.testTag("chat_image_provider_save"),
                    ) {
                        Text("Save image settings")
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                OutlinedTextField(
                    value = imagePromptInput,
                    onValueChange = onPromptChange,
                    label = { Text("Describe the image") },
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_generate_image_input"),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = imagePromptInput.isNotBlank() && !isGenerating && imageProviderConfig.hasApiKey,
                onClick = {
                    val promptToGen = imagePromptInput
                    onPromptChange("")
                    onDismiss()
                    onGenerate(promptToGen)
                },
                modifier = Modifier.testTag("chat_generate_image_submit"),
            ) {
                Text("Generate")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
fun PersonaPickerDialog(
    currentPresetId: String,
    customInstructions: String,
    onSelect: (presetId: String, customInstructions: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedId by remember(currentPresetId) { mutableStateOf(currentPresetId) }
    var customText by remember(customInstructions) { mutableStateOf(customInstructions) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Assistant Persona") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PersonaCatalog.PRESETS.forEach { preset ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selectedId = preset.id }
                            .padding(vertical = 4.dp)
                            .testTag("persona_option_${preset.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedId == preset.id,
                            onClick = { selectedId = preset.id },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(preset.title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                preset.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (selectedId == PersonaCatalog.PRESET_CUSTOM) {
                    OutlinedTextField(
                        value = customText,
                        onValueChange = { customText = it },
                        label = { Text("Custom system instructions") },
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("persona_custom_input"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSelect(selectedId, customText)
                    onDismiss()
                },
                modifier = Modifier.testTag("persona_save_button"),
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
