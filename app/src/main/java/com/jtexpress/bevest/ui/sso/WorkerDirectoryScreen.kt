package com.jtexpress.bevest.ui.sso

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Divider
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.domain.model.UserRole
import com.jtexpress.bevest.domain.model.Worker
import com.jtexpress.bevest.ui.common.BevestScaffold
import com.jtexpress.bevest.ui.common.ConfirmationDialog
import com.jtexpress.bevest.ui.common.EmptyState
import com.jtexpress.bevest.ui.common.ErrorState
import com.jtexpress.bevest.ui.common.FilterOption
import com.jtexpress.bevest.ui.common.FilterRow
import com.jtexpress.bevest.ui.common.ListSkeleton
import com.jtexpress.bevest.ui.common.PrimaryButton
import com.jtexpress.bevest.ui.common.SearchBar
import com.jtexpress.bevest.ui.common.SecondaryButton
import com.jtexpress.bevest.ui.common.SuccessNote
import com.jtexpress.bevest.ui.theme.BevestIcons
import com.jtexpress.bevest.ui.theme.BevestShapes
import com.jtexpress.bevest.ui.theme.LocalStatusPalette
import com.jtexpress.bevest.ui.theme.Spacing
import com.jtexpress.bevest.utils.CsvParseResult
import com.jtexpress.bevest.utils.WorkerCsvHelper

/**
 * The roster.
 *
 * Search and filters both narrow the same list, so the empty state has to say which of
 * the two is responsible — being told "no workers here" when the real answer is "your
 * search matched nothing" sends the user looking for a problem that isn't there.
 */
@Composable
fun WorkerDirectoryScreen(
    user: User,
    onOpenWorker: (String) -> Unit,
    onAddWorker: () -> Unit,
    viewModel: WorkerDirectoryViewModel = hiltViewModel(),
) {
    LaunchedEffect(user.uid) {
        if (user.role == UserRole.SSO) viewModel.start(contractorId = null, siteId = user.siteId)
        else viewModel.start(contractorId = user.contractorId ?: user.uid, siteId = null)
    }
    val state = viewModel.state.collectAsStateWithLifecycle().value
    val bulkState = viewModel.bulkImportState.collectAsStateWithLifecycle().value
    val palette = LocalStatusPalette.current
    val canAdd = user.role == UserRole.SSO
    var pendingDeleteWorker by remember { mutableStateOf<Worker?>(null) }
    var showBulkUploadDialog by remember { mutableStateOf(false) }
    var fabExpanded by remember { mutableStateOf(false) }

    BevestScaffold(
        title = "Workers",
        subtitle = if (user.role == UserRole.SSO) user.siteId else null,
        floatingActionButton = {
            if (canAdd && !state.loading && state.error == null && !state.noSite && state.all.isNotEmpty()) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    AnimatedVisibility(
                        visible = fabExpanded,
                        enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            ExtendedFloatingActionButton(
                                onClick = {
                                    fabExpanded = false
                                    onAddWorker()
                                },
                                icon = {
                                    Icon(
                                        imageVector = BevestIcons.SingleWorkerHardHat,
                                        contentDescription = "Add Worker",
                                    )
                                },
                                text = { Text("Add Worker") },
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            ExtendedFloatingActionButton(
                                onClick = {
                                    fabExpanded = false
                                    viewModel.clearBulkImportState()
                                    showBulkUploadDialog = true
                                },
                                icon = {
                                    Icon(
                                        imageVector = BevestIcons.GroupWorkersHardHat,
                                        contentDescription = "Add Multiple Worker",
                                    )
                                },
                                text = { Text("Add Multiple Worker") },
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }

                    FloatingActionButton(
                        onClick = { fabExpanded = !fabExpanded },
                    ) {
                        Icon(
                            imageVector = if (fabExpanded) Icons.Outlined.Close else BevestIcons.Add,
                            contentDescription = if (fabExpanded) "Close worker actions" else "Add worker options",
                        )
                    }
                }
            }
        },
    ) { padding ->
        when {
            state.loading -> ListSkeleton(modifier = Modifier.padding(padding))

            state.error != null -> ErrorState(state.error, modifier = Modifier.padding(padding))

            state.noSite -> EmptyState(
                title = "No site assigned",
                message = "Ask your contractor to assign you to a project site.",
                icon = BevestIcons.Location,
                modifier = Modifier.padding(padding),
            )

            state.all.isEmpty() -> EmptyState(
                title = "No workers yet",
                message = if (canAdd) {
                    "Register your first worker individually or bulk upload a CSV file to start monitoring."
                } else {
                    "No workers have been registered on this site yet."
                },
                icon = BevestIcons.NoWorkers,
                actionLabel = if (canAdd) "Add worker" else null,
                onAction = if (canAdd) onAddWorker else null,
                secondaryActionLabel = if (canAdd) "Add Multiple Worker" else null,
                onSecondaryAction = if (canAdd) {
                    {
                        viewModel.clearBulkImportState()
                        showBulkUploadDialog = true
                    }
                } else null,
                secondaryActionIcon = BevestIcons.GroupWorkersHardHat,
                modifier = Modifier.padding(padding),
            )

            else -> Column(Modifier.fillMaxSize().padding(padding)) {
                SearchBar(
                    query = state.query,
                    onQueryChange = viewModel::onQuery,
                    placeholder = "Search name or worker ID",
                    modifier = Modifier.padding(
                        horizontal = Spacing.gutter,
                        vertical = Spacing.sm,
                    ),
                )

                FilterRow(
                    options = WorkerFilter.entries.map { f ->
                        FilterOption(
                            key = f.name,
                            label = f.label(),
                            count = state.countFor(f),
                            accent = when (f) {
                                WorkerFilter.WARNING -> palette.warning
                                WorkerFilter.DANGER -> palette.danger
                                WorkerFilter.OFFLINE -> palette.offline
                                else -> null
                            },
                        )
                    },
                    selectedKey = state.filter.name,
                    onSelect = { viewModel.onFilter(WorkerFilter.valueOf(it)) },
                )

                if (state.visible.isEmpty()) {
                    val searching = state.query.isNotBlank()
                    EmptyState(
                        title = if (searching) "No matches" else "Nothing in this view",
                        message = if (searching) {
                            "Nothing matches \"${state.query}\". Try a different name or ID, " +
                                "or clear the filter."
                        } else {
                            "No worker currently has this status."
                        },
                        icon = if (searching) BevestIcons.NoResults else BevestIcons.NoWorkers,
                    )
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = Spacing.gutter,
                            end = Spacing.gutter,
                            top = Spacing.sm,
                            bottom = 96.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    ) {
                        items(state.visible, key = { it.worker.workerId }) { live ->
                            if (canAdd) {
                                SwipeToDeleteWorkerRow(
                                    live = live,
                                    onClick = { onOpenWorker(live.worker.workerId) },
                                    onRequestDelete = { pendingDeleteWorker = live.worker },
                                )
                            } else {
                                WorkerLiveRow(live, onClick = { onOpenWorker(live.worker.workerId) })
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteWorker?.let { w ->
        ConfirmationDialog(
            title = "Delete ${w.fullName.ifBlank { w.workerId }}?",
            message = "This will permanently remove this worker profile and unassign any paired vest.",
            confirmLabel = "Delete",
            onConfirm = {
                viewModel.deleteWorker(w.workerId)
                pendingDeleteWorker = null
            },
            onDismiss = { pendingDeleteWorker = null },
        )
    }

    if (showBulkUploadDialog) {
        BulkUploadWorkersDialog(
            bulkState = bulkState,
            onImport = { rows -> viewModel.bulkCreateWorkers(rows, user) },
            onDismiss = {
                if (!bulkState.importing) {
                    viewModel.clearBulkImportState()
                    showBulkUploadDialog = false
                }
            },
        )
    }
}

@Composable
private fun BulkUploadWorkersDialog(
    bulkState: BulkImportState,
    onImport: (List<com.jtexpress.bevest.utils.BulkWorkerRow>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalStatusPalette.current
    var templateStatus by remember { mutableStateOf<String?>(null) }
    var templateError by remember { mutableStateOf<String?>(null) }
    var selectedFileName by remember { mutableStateOf<String?>(null) }
    var parseResult by remember { mutableStateOf<CsvParseResult?>(null) }
    var fileReadError by remember { mutableStateOf<String?>(null) }

    val saveTemplateLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(WorkerCsvHelper.CSV_TEMPLATE_CONTENT.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: error("Could not open destination file.")
        }.onSuccess {
            templateStatus = "CSV template saved (${WorkerCsvHelper.TEMPLATE_FILE_NAME}). Fill it out and upload it below."
            templateError = null
        }.onFailure { err ->
            templateError = "Failed to save template: ${err.message ?: "Unknown error"}"
            templateStatus = null
        }
    }

    val pickCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameCol >= 0 && cursor.moveToFirst()) cursor.getString(nameCol) else null
            } ?: uri.lastPathSegment ?: "workers.csv"
            val text = context.contentResolver.openInputStream(uri)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                ?: error("Could not read selected file.")
            name to WorkerCsvHelper.parseCsv(text)
        }.onSuccess { (name, parsed) ->
            selectedFileName = name
            parseResult = parsed
            fileReadError = null
        }.onFailure { err ->
            fileReadError = "Failed to read CSV file: ${err.message ?: "Unknown error"}"
            parseResult = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.lg)
                .widthIn(max = 520.dp),
            shape = BevestShapes.card,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Icon(
                        imageVector = BevestIcons.GroupWorkersHardHat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Add Multiple Workers",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Download the CSV template, enter worker details, then upload the file.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Divider()

                // Step 1: Download Template
                Text(
                    text = "1. Download CSV Template",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                SecondaryButton(
                    text = "Download CSV template",
                    icon = Icons.Outlined.Download,
                    enabled = !bulkState.importing,
                    onClick = { saveTemplateLauncher.launch(WorkerCsvHelper.TEMPLATE_FILE_NAME) },
                    modifier = Modifier.fillMaxWidth(),
                )
                templateStatus?.let { SuccessNote(it) }
                templateError?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.danger,
                    )
                }

                Divider()

                // Step 2: Upload Filled CSV
                Text(
                    text = "2. Upload Filled CSV",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                SecondaryButton(
                    text = if (selectedFileName != null) "Choose different CSV file" else "Select CSV file",
                    icon = Icons.Outlined.UploadFile,
                    enabled = !bulkState.importing,
                    onClick = {
                        pickCsvLauncher.launch(
                            arrayOf(
                                "text/csv",
                                "text/comma-separated-values",
                                "text/plain",
                                "application/csv",
                                "*/*",
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                selectedFileName?.let { fileName ->
                    Text(
                        text = "Selected file: $fileName",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                fileReadError?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.danger,
                    )
                }

                parseResult?.let { parsed ->
                    if (parsed.headerError != null) {
                        Text(
                            text = parsed.headerError,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.danger,
                        )
                    } else {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = BevestShapes.card,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(Spacing.md),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "${parsed.validRows.size} worker${if (parsed.validRows.size == 1) "" else "s"} ready to create",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (parsed.validRows.isNotEmpty()) palette.normal else palette.danger,
                                )
                                parsed.validRows.take(5).forEach { row ->
                                    val meta = listOfNotNull(
                                        row.jobPosition,
                                        row.floorNumber?.let { "Floor $it" },
                                    ).joinToString(" · ")
                                    Text(
                                        text = "• ${row.displayName}" + if (meta.isNotBlank()) " ($meta)" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                if (parsed.validRows.size > 5) {
                                    Text(
                                        text = "…and ${parsed.validRows.size - 5} more",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        if (parsed.rowErrors.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${parsed.rowErrors.size} row${if (parsed.rowErrors.size == 1) "" else "s"} skipped due to errors:",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.danger,
                                )
                                parsed.rowErrors.take(5).forEach { err ->
                                    Text(
                                        text = "• $err",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.danger,
                                    )
                                }
                                if (parsed.rowErrors.size > 5) {
                                    Text(
                                        text = "…and ${parsed.rowErrors.size - 5} more row errors",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.danger,
                                    )
                                }
                            }
                        }
                    }
                }

                // Import outcome
                bulkState.summaryMessage?.let { SuccessNote(it) }
                if (bulkState.errors.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        bulkState.errors.take(5).forEach { err ->
                            Text(
                                text = "• $err",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.danger,
                            )
                        }
                    }
                }

                // Dialog Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !bulkState.importing,
                    ) {
                        Text(if (bulkState.createdCount > 0) "Done" else "Cancel")
                    }

                    val readyRows = parseResult?.validRows.orEmpty()
                    if (bulkState.createdCount == 0) {
                        PrimaryButton(
                            text = if (readyRows.isNotEmpty()) {
                                "Create ${readyRows.size} worker${if (readyRows.size == 1) "" else "s"}"
                            } else {
                                "Create workers"
                            },
                            loading = bulkState.importing,
                            enabled = !bulkState.importing && readyRows.isNotEmpty(),
                            onClick = { onImport(readyRows) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeToDeleteWorkerRow(
    live: WorkerLive,
    onClick: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    var offsetX by remember(live.worker.workerId) { mutableFloatStateOf(0f) }
    val thresholdPx = -180f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BevestShapes.card),
    ) {
        if (offsetX < 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(LocalStatusPalette.current.danger)
                    .padding(horizontal = Spacing.lg),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Delete worker",
                        tint = Color.White,
                    )
                    Text(
                        text = "Delete",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .pointerInput(live.worker.workerId) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (offsetX <= thresholdPx) {
                                onRequestDelete()
                            }
                            offsetX = 0f
                        },
                        onDragCancel = { offsetX = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            offsetX = (offsetX + dragAmount).coerceIn(-320f, 0f)
                        },
                    )
                },
        ) {
            WorkerLiveRow(live, onClick = onClick)
        }
    }
}

/** Filter names as an officer would say them, not as the enum spells them. */
private fun WorkerFilter.label(): String = when (this) {
    WorkerFilter.ALL -> "All"
    WorkerFilter.ACTIVE -> "On site"
    WorkerFilter.WARNING -> "Warning"
    WorkerFilter.DANGER -> "Danger"
    WorkerFilter.OFFLINE -> "Offline"
    WorkerFilter.UNASSIGNED -> "No vest"
}
