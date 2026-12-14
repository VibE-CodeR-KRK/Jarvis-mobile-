package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.MemoryFactEntity
import com.example.data.repository.MemoryRepository
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SubScreenTopBar
import com.example.ui.components.TelemetryPill

@Composable
fun MemoryScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    onSetMemoryEnabled: (Boolean) -> Unit,
    onSearchChange: (String) -> Unit,
    onCategoryFilterChange: (String) -> Unit,
    onAddMemoryFact: (category: String, keyLabel: String, content: String, isPinned: Boolean) -> Unit,
    onUpdateMemoryFact: (id: String, category: String, keyLabel: String, content: String, isPinned: Boolean) -> Unit,
    onTogglePin: (String, Boolean) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onExportMemoriesJson: () -> String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var showAddDialog by remember { mutableStateOf(false) }
    var editingFact by remember { mutableStateOf<MemoryFactEntity?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf<String?>(null) }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            val payload = onExportMemoriesJson()
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.toByteArray(Charsets.UTF_8))
                } != null
            }.getOrDefault(false)
            exportStatus = if (ok) "Saved memories to file." else "Could not write export file."
        }
    }

    if (showAddDialog) {
        MemoryFactDialog(
            title = "Add memory",
            confirmLabel = "Save",
            initialCategory = "FACT",
            initialKey = "",
            initialContent = "",
            initialPinned = false,
            onDismiss = { showAddDialog = false },
            onSave = { category, key, content, pinned ->
                onAddMemoryFact(category, key, content, pinned)
                showAddDialog = false
            },
        )
    }

    editingFact?.let { fact ->
        MemoryFactDialog(
            title = "Edit memory",
            confirmLabel = "Update",
            initialCategory = fact.category,
            initialKey = fact.keyLabel,
            initialContent = fact.content,
            initialPinned = fact.isPinned,
            onDismiss = { editingFact = null },
            onSave = { category, key, content, pinned ->
                onUpdateMemoryFact(fact.id, category, key, content, pinned)
                editingFact = null
            },
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Export memories") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Exports ${state.memoryProfile.totalUserFactCount} saved facts as a readable JSON file. Nothing is sent over the network unless you choose to share it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            saveDocumentLauncher.launch("palm-memories.json")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("memory_export_save_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FileDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save JSON file")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            val json = onExportMemoriesJson()
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_SUBJECT, "PALM Memories")
                                putExtra(Intent.EXTRA_TEXT, json)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(sendIntent, "Share PALM memories"))
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("memory_export_share_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Share JSON")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Close")
                }
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Memory",
            subtitle = "Saved privately on this phone",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                HairlineCard(highlighted = state.memoryEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Remember across all chats",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (state.memoryEnabled) {
                                    "Learns facts only from your own messages. Never saves passwords, card numbers, or ID numbers."
                                } else {
                                    "Memory is paused. PALM will not save new facts or use saved ones in chat."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = state.memoryEnabled,
                            onCheckedChange = onSetMemoryEnabled,
                            modifier = Modifier.testTag("memory_enabled_switch"),
                        )
                    }
                }
            }

            val profile = state.memoryProfile
            if (profile.userName != null || profile.birthDate != null || profile.displayAge != null) {
                item {
                    HairlineCard {
                        Text(
                            text = "Profile summary",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        profile.userName?.let { name ->
                            ProfileDetailRow(label = "Name", value = name)
                        }
                        profile.birthDate?.let { dob ->
                            val value = profile.computedAge?.let { "$dob (age $it)" } ?: dob
                            ProfileDetailRow(label = "Birth date", value = value)
                        } ?: profile.staticAge?.let { age ->
                            ProfileDetailRow(label = "Age", value = "$age")
                        }
                        ProfileDetailRow(
                            label = "Pinned facts",
                            value = "${profile.pinnedCount} of ${profile.totalUserFactCount}",
                        )
                    }
                }
            }

            if (exportStatus != null) {
                item {
                    Text(
                        text = exportStatus.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = state.memorySearchQuery,
                        onValueChange = onSearchChange,
                        placeholder = { Text("Search memories...") },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = "Search")
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("memory_search_input"),
                    )
                    IconButton(
                        onClick = { showExportDialog = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("memory_export_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FileDownload,
                            contentDescription = "Export memories",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { showAddDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp, minWidth = 48.dp)
                            .testTag("memory_add_button"),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "Add memory")
                    }
                }
            }

            item {
                val categories = listOf("ALL", "FACT", "PREFERENCE", "CONTEXT", "WORKFLOW")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = state.memoryCategoryFilter == cat,
                            onClick = { onCategoryFilterChange(cat) },
                            label = { Text(cat) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            modifier = Modifier.testTag("memory_filter_$cat"),
                        )
                    }
                }
            }

            item {
                SectionHeader(
                    title = "Saved facts (${state.memoryFacts.size})",
                    subtitle = "Pinned items and your profile are always kept within a fixed size limit",
                )
            }

            if (state.memoryFacts.isEmpty()) {
                item {
                    HairlineCard {
                        Text(
                            text = if (state.memorySearchQuery.isNotBlank()) {
                                "No saved memories match your search."
                            } else {
                                "Nothing saved yet. Tell PALM your name, birthday, or preferences in chat — or tap + to add one."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(state.memoryFacts, key = { it.id }) { fact ->
                    val isStarter = fact.id in MemoryRepository.STARTER_MEMORY_IDS
                    HairlineCard(highlighted = fact.isPinned && !isStarter) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TelemetryPill(label = if (isStarter) "SYSTEM NOTE" else fact.category)
                            Row {
                                IconButton(
                                    onClick = { editingFact = fact },
                                    modifier = Modifier.testTag("memory_edit_${fact.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = "Edit memory",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onTogglePin(fact.id, fact.isPinned) },
                                    modifier = Modifier.testTag("memory_pin_${fact.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PushPin,
                                        contentDescription = if (fact.isPinned) "Unpin memory" else "Pin memory",
                                        tint = if (fact.isPinned) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteMemory(fact.id) },
                                    modifier = Modifier.testTag("memory_delete_${fact.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete memory",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = fact.keyLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        val displayContent = if (fact.keyLabel.equals("Birth Date", ignoreCase = true) && state.memoryProfile.computedAge != null) {
                            "${fact.content} (age ${state.memoryProfile.computedAge})"
                        } else {
                            fact.content
                        }
                        Text(
                            text = displayContent,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                SectionHeader(
                    title = "Saved chats (${state.conversations.size})",
                    subtitle = "Delete individual chat threads",
                )
            }

            items(state.conversations, key = { it.id }) { conv ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = conv.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = "Model: ${conv.modelId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = { onDeleteConversation(conv.id) },
                            modifier = Modifier.testTag("conv_delete_${conv.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "Delete conversation",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
            }
        }
    }
}

@Composable
private fun ProfileDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun MemoryFactDialog(
    title: String,
    confirmLabel: String,
    initialCategory: String,
    initialKey: String,
    initialContent: String,
    initialPinned: Boolean,
    onDismiss: () -> Unit,
    onSave: (category: String, key: String, content: String, isPinned: Boolean) -> Unit,
) {
    var category by remember(initialCategory) { mutableStateOf(initialCategory) }
    var keyLabel by remember(initialKey) { mutableStateOf(initialKey) }
    var content by remember(initialContent) { mutableStateOf(initialContent) }
    var isPinned by remember(initialPinned) { mutableStateOf(initialPinned) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("FACT", "PREFERENCE", "CONTEXT", "WORKFLOW").forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat) },
                        )
                    }
                }
                OutlinedTextField(
                    value = keyLabel,
                    onValueChange = { keyLabel = it },
                    label = { Text("Label (e.g. User Name, Birth Date)") },
                    singleLine = true,
                    modifier = Modifier.testTag("add_memory_key_input"),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Fact (use YYYY-MM-DD for birth date)") },
                    minLines = 2,
                    modifier = Modifier.testTag("add_memory_content_input"),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = isPinned,
                        onCheckedChange = { isPinned = it },
                        modifier = Modifier.testTag("add_memory_pin_checkbox"),
                    )
                    Text(
                        text = "Pin to profile (always included)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(category, keyLabel, content, isPinned) },
                enabled = keyLabel.isNotBlank() && content.isNotBlank(),
                modifier = Modifier.testTag("add_memory_save_button"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
