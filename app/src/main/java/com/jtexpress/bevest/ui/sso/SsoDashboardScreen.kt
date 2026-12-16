package com.jtexpress.bevest.ui.sso

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jtexpress.bevest.ui.common.ErrorNote
import com.jtexpress.bevest.domain.safety.MonitorHealth
import com.jtexpress.bevest.domain.model.SafetyStatus
import com.jtexpress.bevest.domain.model.Shift
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.ui.common.BevestCard
import com.jtexpress.bevest.ui.common.BevestScaffold
import com.jtexpress.bevest.ui.common.DashboardSkeleton
import com.jtexpress.bevest.ui.common.EmergencyBanner
import com.jtexpress.bevest.ui.common.EmptyState
import com.jtexpress.bevest.ui.common.ErrorState
import com.jtexpress.bevest.ui.common.LastUpdatedLabel
import com.jtexpress.bevest.ui.common.ProfileAction
import com.jtexpress.bevest.ui.common.SectionHeader
import com.jtexpress.bevest.ui.common.SiteCount
import com.jtexpress.bevest.ui.common.SiteStatusPanel
import com.jtexpress.bevest.ui.common.StatusChip
import com.jtexpress.bevest.ui.common.WorkerAvatar
import com.jtexpress.bevest.ui.common.label
import com.jtexpress.bevest.ui.common.responseLine
import com.jtexpress.bevest.ui.theme.BevestIcons
import com.jtexpress.bevest.ui.theme.BevestShapes
import com.jtexpress.bevest.ui.theme.ComponentHeight
import com.jtexpress.bevest.ui.theme.Elevation
import com.jtexpress.bevest.ui.theme.IconSize
import com.jtexpress.bevest.ui.theme.LocalStatusPalette
import com.jtexpress.bevest.ui.theme.Spacing
import com.jtexpress.bevest.utils.DateTimeUtils

/**
 * The officer's home screen.
 */
@Composable
fun SsoDashboardScreen(
    user: User,
    onOpenWorker: (String) -> Unit,
    onOpenAlert: (String) -> Unit,
    onOpenAlerts: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenShiftCheck: () -> Unit,
    viewModel: SsoDashboardViewModel = hiltViewModel(),
) {
    LaunchedEffect(user.siteId) { viewModel.start(user.siteId) }
    val state = viewModel.state.collectAsStateWithLifecycle().value
    val health = viewModel.monitorHealth.collectAsStateWithLifecycle().value
    val shift = viewModel.shift.collectAsStateWithLifecycle().value
    val palette = LocalStatusPalette.current
    // Which count in the status panel was tapped; its workers show in a sheet.
    var openGroup by remember { mutableStateOf<StatusGroup?>(null) }

    // Someone in danger is opened at their alert — the same page the danger banner and
    // notification open — so the officer can acknowledge straight away.
    val openDangerOrWorker: (String) -> Unit = { id ->
        state.dangerAlertFor(id)?.let { onOpenAlert(it.alertId) } ?: onOpenWorker(id)
    }

    openGroup?.let { group ->
        StatusGroupSheet(
            group = group,
            workers = state.workers.filter(group.matches),
            onOpenWorker = { id ->
                openGroup = null
                if (group == StatusGroup.DANGER) openDangerOrWorker(id) else onOpenWorker(id)
            },
            onDismiss = { openGroup = null },
        )
    }

    BevestScaffold(
        title = "Safety dashboard",
        subtitle = user.siteId,
        actions = {
            IconButton(
                onClick = viewModel::refreshReadings,
                enabled = !state.refreshing,
            ) {
                if (state.refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        imageVector = BevestIcons.Refresh,
                        contentDescription = "Refresh live readings",
                    )
                }
            }
            ProfileAction(user, onClick = onOpenProfile)
        },
    ) { padding ->
        when {
            state.loading -> DashboardSkeleton(Modifier.padding(padding))

            state.error != null -> ErrorState(state.error, modifier = Modifier.padding(padding))

            state.noSite -> EmptyState(
                title = "No site assigned",
                message = "Your account isn't linked to a project site yet. Ask your " +
                    "contractor to assign one so monitoring can begin.",
                icon = BevestIcons.Location,
                modifier = Modifier.padding(padding),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(
                    start = Spacing.gutter,
                    end = Spacing.gutter,
                    top = Spacing.md,
                    bottom = Spacing.xxl,
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                // 0. If this phone can't see the site, nothing below can be trusted.
                if (health is MonitorHealth.Degraded) {
                    item(key = "monitor-health") {
                        ErrorNote(
                            "Live monitoring interrupted — reconnecting. Alerts may be delayed " +
                                "until it recovers. (${health.reason})",
                        )
                    }
                }

                // 1. An active emergency outranks everything, including the summary.
                state.topEmergencyAlert?.let { alert ->
                    item(key = "emergency") {
                        val name = state.workers
                            .firstOrNull { it.worker.workerId == alert.workerId }
                            ?.worker?.fullName
                            ?.takeIf { it.isNotBlank() }
                            ?: alert.workerId
                        EmergencyBanner(
                            workerName = name,
                            reason = alert.message,
                            onView = { onOpenAlert(alert.alertId) },
                            responder = alert.responseLine(),
                        )
                    }
                }

                // 2. The verdict. One glance should settle whether to act.
                item(key = "site-status") {
                    SiteStatusPanel(
                        status = state.worstStatus,
                        headline = state.headline,
                        supporting = state.supporting,
                        live = state.workers.any { !it.stale },
                        counts = listOf(
                            SiteCount(state.onSiteCount, "On site", onClick = { openGroup = StatusGroup.ON_SITE }),
                            SiteCount(state.warningCount, "Warning", palette.warning, onClick = { openGroup = StatusGroup.WARNING }),
                            SiteCount(
                                state.dangerCount,
                                "Danger",
                                palette.danger,
                                onClick = {
                                    // One worker in danger: go straight to their alert.
                                    val inDanger = state.workers.filter(StatusGroup.DANGER.matches)
                                    val only = inDanger.singleOrNull()?.worker?.workerId
                                    val alert = only?.let { state.dangerAlertFor(it) }
                                    if (alert != null) onOpenAlert(alert.alertId) else openGroup = StatusGroup.DANGER
                                },
                            ),
                            SiteCount(state.offlineCount, "Offline", palette.offline, onClick = { openGroup = StatusGroup.OFFLINE }),
                        ),
                        modifier = Modifier.animateContentSize(),
                    )
                }

                // 2b. The start-of-shift check: a prompt until it's done, then a record.
                if (state.workers.isNotEmpty()) {
                    item(key = "shift") { ShiftCard(shift, onClick = onOpenShiftCheck) }
                }

                // 3. What needs attention right now, if anything does. Hidden entirely
                //    when clear — an empty "Active alerts" heading is just noise.
                if (state.activeAlerts.isNotEmpty()) {
                    item(key = "alerts-header") {
                        SectionHeader(
                            title = "Needs attention",
                            supporting = "${state.activeAlerts.size} active",
                        ) {
                            TextButton(onClick = onOpenAlerts) { Text("See all") }
                        }
                    }
                    items(
                        state.activeAlerts.take(3),
                        key = { "alert-${it.alertId}" },
                    ) { alert ->
                        val name = state.workers
                            .firstOrNull { it.worker.workerId == alert.workerId }
                            ?.worker?.fullName
                            ?.takeIf { it.isNotBlank() }
                            ?: "Worker ${alert.workerId}"
                        AlertRow(
                            alert = alert,
                            workerName = name,
                            onClick = { onOpenAlert(alert.alertId) },
                        )
                    }
                }

                // 4. The roster, worst status first.
                item(key = "roster-header") {
                    SectionHeader(
                        title = "Workers",
                        supporting = "Sorted by status",
                    ) {
                        Text(
                            "${state.workers.size}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (state.workers.isEmpty()) {
                    item(key = "roster-empty") {
                        EmptyState(
                            title = "No workers yet",
                            message = "Register a worker and pair them with a vest to " +
                                "start monitoring this site.",
                            icon = BevestIcons.NoWorkers,
                            modifier = Modifier.heightIn(min = 220.dp),
                        )
                    }
                } else {
                    items(state.workers, key = { it.worker.workerId }) { live ->
                        WorkerLiveRow(live, onClick = { onOpenWorker(live.worker.workerId) })
                    }
                }
            }
        }
    }
}

/**
 * Before the shift: a prompt to run the check. After: who started it, and whether
 * anything was left unready, so a second officer arriving later knows.
 */
@Composable
private fun ShiftCard(shift: Shift?, onClick: () -> Unit) {
    val palette = LocalStatusPalette.current
    val issues = shift?.let { it.workerCount - it.readyCount } ?: 0
    val color = when {
        shift == null -> palette.warning
        issues > 0 -> palette.warning
        else -> palette.normal
    }
    BevestCard(onClick = onClick, accent = color) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Icon(BevestIcons.Timer, contentDescription = null, tint = color, modifier = Modifier.size(IconSize.medium))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (shift == null) "Start-of-shift check" else "Shift started ${DateTimeUtils.timeOfDay(shift.startedAt)}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    when {
                        shift == null -> "Check every vest is on and charged before work starts."
                        issues > 0 -> "By ${shift.startedByName} · $issues not ready. Tap to recheck."
                        else -> "By ${shift.startedByName} · everyone ready"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The groups behind the status panel's counts, matching how each count is computed. */
private enum class StatusGroup(val title: String, val matches: (WorkerLive) -> Boolean) {
    ON_SITE("On site", { it.status != SafetyStatus.OFFLINE }),
    WARNING("Warning", { it.status == SafetyStatus.WARNING }),
    DANGER("Danger", { it.status == SafetyStatus.DANGER || it.status == SafetyStatus.EMERGENCY }),
    OFFLINE("Offline", { it.status == SafetyStatus.OFFLINE }),
}

/** The workers behind one count, with their live readings; tap one to open them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatusGroupSheet(
    group: StatusGroup,
    workers: List<WorkerLive>,
    onOpenWorker: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.padding(horizontal = Spacing.gutter),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            SectionHeader(
                title = group.title,
                supporting = if (workers.size == 1) "1 worker" else "${workers.size} workers",
            )
            if (workers.isEmpty()) {
                EmptyState(
                    title = "No workers here",
                    message = "Nobody on this site is ${group.title.lowercase()} right now.",
                    icon = BevestIcons.NoWorkers,
                    modifier = Modifier.heightIn(min = 180.dp),
                )
                Spacer(Modifier.height(Spacing.xl))
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                    contentPadding = PaddingValues(bottom = Spacing.xxl),
                ) {
                    items(workers, key = { it.worker.workerId }) { live ->
                        WorkerLiveRow(live, onClick = { onOpenWorker(live.worker.workerId) })
                    }
                }
            }
        }
    }
}

/**
 * A worker in a list: avatar ringed with their status color, name, ID, live vitals,
 * freshness, and a status chip. Recognition first, detail second.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkerLiveRow(
    live: WorkerLive,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalStatusPalette.current
    // A row for someone in trouble borders in their status color, so the list can be
    // scanned by edge alone before any name is read.
    val urgent = live.status == SafetyStatus.DANGER || live.status == SafetyStatus.EMERGENCY

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ComponentHeight.listRow)
            .clip(BevestShapes.card)
            .clickable(onClick = onClick),
        shape = BevestShapes.card,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (urgent) {
                palette.forStatus(live.status).copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        shadowElevation = Elevation.card,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            WorkerAvatar(
                name = live.worker.fullName.ifBlank { live.worker.workerId },
                photoUrl = live.worker.photoUrl,
                status = live.status,
            )
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            live.worker.fullName.ifBlank { live.worker.workerId },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                live.worker.workerId,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                            live.reading?.let { r ->
                                val hr = r.heartRate
                                if (hr != null || r.hrContact != null) {
                                    val validHr = hr != null && hr > 0
                                    val hrLabel = when {
                                        validHr -> "$hr"
                                        r.hrContact == true -> "..."
                                        else -> "No contact"
                                    }
                                    val hrTint = when {
                                        !validHr -> palette.offline
                                        live.hrStatus == SafetyStatus.DANGER || live.hrStatus == SafetyStatus.EMERGENCY -> palette.danger
                                        live.hrStatus == SafetyStatus.WARNING -> palette.warning
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    VitalInline(
                                        icon = BevestIcons.HeartRate,
                                        value = hrLabel,
                                        tint = hrTint,
                                        bold = validHr && live.hrStatus != SafetyStatus.NORMAL,
                                    )
                                }
                            }
                            live.reading?.temperature?.let { t ->
                                val tempTint = when (live.tempStatus) {
                                    SafetyStatus.DANGER, SafetyStatus.EMERGENCY -> palette.danger
                                    SafetyStatus.WARNING -> palette.warning
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                VitalInline(
                                    icon = BevestIcons.Temperature,
                                    value = "%.1f°".format(t),
                                    tint = tempTint,
                                    bold = live.tempStatus != SafetyStatus.NORMAL,
                                )
                            }
                        }
                    }
                    StatusChip(live.status, compact = true)
                }
                LastUpdatedLabel(live.lastUpdate, live.stale)
            }
        }
    }
}

@Composable
private fun VitalInline(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    bold: Boolean = false,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(IconSize.inline),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = tint,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}
