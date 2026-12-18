package com.jtexpress.bevest.ui.contractor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jtexpress.bevest.domain.model.ProjectSite
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.ui.common.BevestCard
import com.jtexpress.bevest.ui.common.BevestScaffold
import com.jtexpress.bevest.ui.common.ConfirmationDialog
import com.jtexpress.bevest.ui.common.DangerButton
import com.jtexpress.bevest.ui.common.EmptyState
import com.jtexpress.bevest.ui.common.ErrorNote
import com.jtexpress.bevest.ui.common.ErrorState
import com.jtexpress.bevest.ui.common.FormField
import com.jtexpress.bevest.ui.common.FormSection
import com.jtexpress.bevest.ui.common.ListSkeleton
import com.jtexpress.bevest.ui.common.PrimaryButton
import com.jtexpress.bevest.ui.common.SecondaryButton
import com.jtexpress.bevest.ui.theme.BevestIcons
import com.jtexpress.bevest.ui.theme.BevestShapes
import com.jtexpress.bevest.ui.theme.IconSize
import com.jtexpress.bevest.ui.theme.Spacing

/**
 * The contractor's project sites — create, edit and delete them, as on the web's
 * "Project Sites" page. Officers and workers are assigned to one of these.
 */
@Composable
fun ContractorSitesScreen(
    user: User,
    onAdd: () -> Unit,
    onEdit: (siteId: String) -> Unit,
    viewModel: ContractorSitesViewModel = hiltViewModel(),
) {
    val contractorId = user.contractorId ?: user.uid
    LaunchedEffect(contractorId) { viewModel.start(contractorId) }
    val state = viewModel.state.collectAsStateWithLifecycle().value
    var pendingDelete by remember { mutableStateOf<ProjectSite?>(null) }

    BevestScaffold(
        title = "Project sites",
        subtitle = "Where your officers and workers are assigned",
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(BevestIcons.Add, contentDescription = null) },
                text = { Text("Add site") },
            )
        },
    ) { padding ->
        when {
            state.loading -> ListSkeleton(modifier = Modifier.padding(padding))
            state.error != null -> ErrorState(state.error, modifier = Modifier.padding(padding))
            state.sites.isEmpty() -> EmptyState(
                title = "No project sites yet",
                message = "Add a site, then assign Site Safety Officers to it. " +
                    "Officers add the workers at their site.",
                icon = BevestIcons.Location,
                actionLabel = "Add site",
                onAction = onAdd,
                modifier = Modifier.padding(padding),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(
                    start = Spacing.gutter,
                    end = Spacing.gutter,
                    top = Spacing.md,
                    bottom = 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                state.message?.let { msg ->
                    item(key = "message") {
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(state.sites, key = { it.projectId }) { site ->
                    SiteRow(
                        site = site,
                        ssoCount = state.ssosOn(site).size,
                        workerCount = state.workersOn(site).size,
                        onEdit = { onEdit(site.projectId) },
                        onDelete = { pendingDelete = site },
                    )
                }
            }
        }
    }

    pendingDelete?.let { site ->
        val ssos = state.ssosOn(site).size
        val workers = state.workersOn(site).size
        val notes = buildList {
            if (ssos > 0) add("$ssos Site Safety Officer${if (ssos == 1) "" else "s"} will be unassigned from this site.")
            if (workers > 0) add("$workers worker${if (workers == 1) "" else "s"} will be unassigned from this site.")
        }
        ConfirmationDialog(
            title = "Delete project site?",
            message = "Permanently delete \"${site.name}\"?" +
                (if (notes.isNotEmpty()) "\n\n" + notes.joinToString(" ") else "") +
                "\n\nThis can't be undone.",
            confirmLabel = "Delete site",
            onConfirm = {
                pendingDelete = null
                viewModel.delete(site, user.uid)
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun SiteRow(
    site: ProjectSite,
    ssoCount: Int,
    workerCount: Int,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    BevestCard(onClick = onEdit) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Icon(
                BevestIcons.Location,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(IconSize.large),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(site.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    site.location.ifBlank { "No address" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Site ID ${site.projectId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(Spacing.sm))
        Text(
            buildString {
                append("$ssoCount officer${if (ssoCount == 1) "" else "s"} · ")
                append("$workerCount worker${if (workerCount == 1) "" else "s"}")
                site.startDate?.let { append(" · Starts $it") }
                site.durationMonths?.let { append(" · $it month${if (it == 1) "" else "s"}") }
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(Spacing.md))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            SecondaryButton(text = "Edit", onClick = onEdit, modifier = Modifier.weight(1f))
            DangerButton(text = "Delete", onClick = onDelete, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun SiteFormScreen(
    user: User,
    onDone: () -> Unit,
    viewModel: SiteFormViewModel = hiltViewModel(),
) {
    val contractorId = user.contractorId ?: user.uid
    val state = viewModel.state.collectAsStateWithLifecycle().value
    LaunchedEffect(state.saved) { if (state.saved) onDone() }
    val save = { viewModel.save(contractorId, user.uid) }

    BevestScaffold(
        title = if (state.isEditing) "Edit site" else "Add site",
        subtitle = "Project site",
        onBack = onDone,
    ) { padding ->
        if (state.loading) {
            ListSkeleton(modifier = Modifier.padding(padding))
            return@BevestScaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.gutter, vertical = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.xl),
        ) {
            FormSection(title = "Site") {
                FormField(
                    state.name,
                    { viewModel.update("name", it) },
                    "Site name",
                    error = state.errors["name"],
                    required = true,
                )
                FormField(
                    state.address,
                    { viewModel.update("address", it) },
                    "Address",
                    helper = "Street, city — shown to officers and on reports",
                    singleLine = false,
                )
            }
            FormSection(title = "Schedule") {
                FormField(
                    state.startDate,
                    { viewModel.update("startDate", it) },
                    "Start date (Optional)",
                    error = state.errors["startDate"],
                    helper = "YYYY-MM-DD",
                    keyboardType = KeyboardType.Number,
                )
                FormField(
                    state.durationMonths,
                    { viewModel.update("durationMonths", it) },
                    "Duration in months (Optional)",
                    error = state.errors["durationMonths"],
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                    onImeAction = save,
                )
            }
            if (state.isEditing) {
                Text(
                    "Site ID ${state.siteId} stays the same, so assigned officers and workers keep it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.formError?.let { ErrorNote(it) }
            PrimaryButton(
                text = if (state.isEditing) "Save changes" else "Create site",
                onClick = save,
                loading = state.saving,
                loadingText = "Saving…",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.lg))
        }
    }
}

/** Value [SiteDropdown] reports when "Create a new site" is picked. */
const val CREATE_NEW_SITE = "__create_new_site__"

/**
 * Pick one of the contractor's real sites (or none), instead of typing a site ID, so a
 * typo can't assign an officer to a site that doesn't exist. With [allowCreate], the
 * last option is "Create a new site", reported as [CREATE_NEW_SITE].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteDropdown(
    sites: List<ProjectSite>,
    selectedId: String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    allowCreate: Boolean = false,
    error: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = when {
        selectedId == CREATE_NEW_SITE -> "Create a new site"
        selectedId.isBlank() -> "No site assigned"
        else -> siteLabel(sites, selectedId)
    }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = label,
            onValueChange = {},
            readOnly = true,
            label = { Text("Site") },
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = BevestShapes.control,
            modifier = Modifier.menuAnchor().fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("No site assigned") }, onClick = { onPick(""); expanded = false })
            sites.forEach { site ->
                DropdownMenuItem(
                    text = { Text(site.name + if (site.location.isNotBlank()) " — ${site.location}" else "") },
                    onClick = { onPick(site.projectId); expanded = false },
                )
            }
            if (allowCreate) {
                DropdownMenuItem(
                    text = { Text("+ Create a new site") },
                    onClick = { onPick(CREATE_NEW_SITE); expanded = false },
                )
            }
        }
    }
}
