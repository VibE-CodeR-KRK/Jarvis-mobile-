package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.JarvisUiState
import com.example.ui.components.HairlineCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SubScreenTopBar
import com.example.ui.components.TelemetryPill

@Composable
fun MemoryScreen(
    state: JarvisUiState,
    onBack: () -> Unit,
    onSearchChange: (String) -> Unit,
    onCategoryFilterChange: (String) -> Unit,
    onAddMemoryFact: (category: String, keyLabel: String, content: String) -> Unit,
    onTogglePin: (String, Boolean) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAddDialog by remember { mutableStateOf(false) }

    if (showAddDialog) {
        AddMemoryFactDialog(
            onDismiss = { showAddDialog = false },
            onSave = { category, key, content ->
                onAddMemoryFact(category, key, content)
                showAddDialog = false
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        SubScreenTopBar(
            title = "Memory Manager",
            subtitle = "Real Room SQLite local storage",
            onBack = onBack,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                com.example.ui.components.PrototypeDisclosureBanner(
                    text = "Persistent AI memory auto-injection is deferred in PALM V1 (defaults OFF in Chat) until full inspect, edit, export, and delete controls are finalized. Existing records stay strictly local in Room.",
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = state.memorySearchQuery,
                        onValueChange = onSearchChange,
                        placeholder = { Text("Search Room memories...") },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = "Search")
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("memory_search_input"),
                    )
                    Button(
                        onClick = { showAddDialog = true },
                        modifier = Modifier.testTag("memory_add_button"),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "Add memory")
                    }
                }
            }

            item {
                val categories = listOf("ALL", "CONTEXT", "PREFERENCE", "WORKFLOW", "FACT")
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
                    title = "Local Notes (${state.memoryFacts.size})",
                    subtitle = "Auto-injection deferred in PALM V1 (toggle opt-in inside Chat)",
                )
            }

            if (state.memoryFacts.isEmpty()) {
                item {
                    HairlineCard {
                        Text(
                            text = "No matching memory records in Room database.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(state.memoryFacts, key = { it.id }) { fact ->
                    HairlineCard(highlighted = fact.isPinned) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TelemetryPill(label = fact.category)
                            Row {
                                IconButton(
                                    onClick = { onTogglePin(fact.id, fact.isPinned) },
                                    modifier = Modifier.testTag("memory_pin_${fact.id}"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PushPin,
                                        contentDescription = "Pin memory",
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
                        Text(
                            text = fact.content,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
                SectionHeader(
                    title = "Saved Threads (${state.conversations.size})",
                    subtitle = "Delete individual Room conversation logs",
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
private fun AddMemoryFactDialog(
    onDismiss: () -> Unit,
    onSave: (category: String, key: String, content: String) -> Unit,
) {
    var category by remember { mutableStateOf("CONTEXT") }
    var keyLabel by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Store Local Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("CONTEXT", "PREFERENCE", "FACT").forEach { cat ->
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
                    label = { Text("Label (e.g. Build Target)") },
                    singleLine = true,
                    modifier = Modifier.testTag("add_memory_key_input"),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Fact stored in Room SQLite") },
                    minLines = 2,
                    modifier = Modifier.testTag("add_memory_content_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(category, keyLabel, content) },
                enabled = keyLabel.isNotBlank() && content.isNotBlank(),
                modifier = Modifier.testTag("add_memory_save_button"),
            ) {
                Text("Save Locally")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
