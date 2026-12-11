// app/src/main/java/com/mohammed/callrec/ui/RecordingsScreen.kt
package com.mohammed.callrec.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mohammed.callrec.R
import com.mohammed.callrec.data.RecordingEntity
import com.mohammed.callrec.telephony.CallDirection
import com.mohammed.callrec.ui.theme.CallRecTheme

private enum class RecordingsFilter(@StringRes val labelRes: Int) {
    ALL(R.string.filter_all),
    INCOMING(R.string.filter_incoming),
    OUTGOING(R.string.filter_outgoing),
    STARRED(R.string.filter_starred)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordingsScreen(
    recordings: List<RecordingEntity>,
    onSelectRecording: (RecordingEntity) -> Unit,
    onToggleStar: (RecordingEntity) -> Unit,
    onDeleteSelected: (List<Long>) -> Unit,
    modifier: Modifier = Modifier
) {
    val statusColors = CallRecTheme.statusColors
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(RecordingsFilter.ALL) }
    var selectedIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    var showConfirmDeleteDialog by remember { mutableStateOf(false) }

    val selectionMode = selectedIds.isNotEmpty()

    BackHandler(enabled = selectionMode) {
        selectedIds = emptySet()
    }

    val filteredRecordings = remember(recordings, searchQuery, activeFilter) {
        val query = searchQuery.trim()
        recordings.filter { item ->
            val matchesFilter = when (activeFilter) {
                RecordingsFilter.ALL -> true
                RecordingsFilter.INCOMING -> item.direction == CallDirection.INCOMING.name
                RecordingsFilter.OUTGOING -> item.direction == CallDirection.OUTGOING.name
                RecordingsFilter.STARRED -> item.starred
            }
            val matchesQuery = query.isEmpty() ||
                (item.contactName?.contains(query, ignoreCase = true) == true) ||
                (item.phoneNumber?.contains(query, ignoreCase = true) == true) ||
                item.notes.contains(query, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    fun toggleSelection(id: Long) {
        selectedIds = if (id in selectedIds) {
            selectedIds - id
        } else {
            selectedIds + id
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selectionMode) {
                item(key = "recordings_selection_bar") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recordings_selection_bar"),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                IconButton(
                                    onClick = { selectedIds = emptySet() },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("recordings_cancel_selection_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.cd_cancel_selection),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.recordings_selected_count, selectedIds.size),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        val allFilteredIds = filteredRecordings.map { it.id }.toSet()
                                        selectedIds = if (selectedIds.containsAll(allFilteredIds)) {
                                            emptySet()
                                        } else {
                                            allFilteredIds
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("recordings_select_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.SelectAll,
                                        contentDescription = stringResource(R.string.cd_select_all),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }

                                FilledTonalButton(
                                    onClick = { showConfirmDeleteDialog = true },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("recordings_delete_selected_button"),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = statusColors.problemContainer,
                                        contentColor = statusColors.onProblemContainer
                                    )
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = stringResource(R.string.recordings_delete_selected))
                                }
                            }
                        }
                    }
                }
            }

            item(key = "recordings_search_bar") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("recordings_search_input"),
                    placeholder = { Text(text = stringResource(R.string.recordings_search_placeholder)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = stringResource(R.string.cd_search)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.cd_clear_search)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium
                )
            }

            item(key = "recordings_filters_flowrow") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RecordingsFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            modifier = Modifier.testTag("recordings_filter_${filter.name.lowercase()}"),
                            label = { Text(text = stringResource(filter.labelRes)) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                    }
                }
            }

            if (filteredRecordings.isEmpty()) {
                item(key = "recordings_empty_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (recordings.isEmpty()) Icons.Filled.GraphicEq else Icons.Filled.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(40.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (recordings.isEmpty()) R.string.recordings_empty_title
                                    else R.string.recordings_no_results_title
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = stringResource(
                                    if (recordings.isEmpty()) R.string.recordings_empty_subtitle
                                    else R.string.recordings_no_results_subtitle
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                items(filteredRecordings, key = { it.id }) { recording ->
                    RecordingItem(
                        recording = recording,
                        isSelected = recording.id in selectedIds,
                        selectionMode = selectionMode,
                        onClick = {
                            if (selectionMode) {
                                toggleSelection(recording.id)
                            } else {
                                onSelectRecording(recording)
                            }
                        },
                        onLongClick = { toggleSelection(recording.id) },
                        onToggleStar = { onToggleStar(recording) }
                    )
                }
            }

            item(key = "recordings_bottom_spacer") {
                Spacer(modifier = Modifier.height(14.dp))
            }
        }
    }

    if (showConfirmDeleteDialog) {
        val count = selectedIds.size
        AlertDialog(
            onDismissRequest = { showConfirmDeleteDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(text = stringResource(R.string.recordings_bulk_delete_title, count)) },
            text = {
                Text(
                    text = stringResource(R.string.recordings_bulk_delete_body),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val idsToDelete = selectedIds.toList()
                        showConfirmDeleteDialog = false
                        selectedIds = emptySet()
                        onDeleteSelected(idsToDelete)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = statusColors.problem),
                    modifier = Modifier.testTag("recordings_confirm_bulk_delete_button")
                ) {
                    Text(text = stringResource(R.string.recordings_bulk_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDeleteDialog = false }) {
                    Text(text = stringResource(R.string.dialog_cancel))
                }
            }
        )
    }
}
