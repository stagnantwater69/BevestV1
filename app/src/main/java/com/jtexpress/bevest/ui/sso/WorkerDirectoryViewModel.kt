package com.jtexpress.bevest.ui.sso

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.jtexpress.bevest.domain.model.SafetyStatus
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.domain.model.Worker
import com.jtexpress.bevest.domain.repository.AlertRepository
import com.jtexpress.bevest.domain.repository.MonitoringRepository
import com.jtexpress.bevest.domain.repository.SettingsRepository
import com.jtexpress.bevest.domain.repository.WorkerRepository
import com.jtexpress.bevest.domain.safety.SafetyStatusEngine
import com.jtexpress.bevest.utils.AppError
import com.jtexpress.bevest.utils.BulkWorkerRow
import com.jtexpress.bevest.utils.Outcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

enum class WorkerFilter { ALL, ACTIVE, WARNING, DANGER, OFFLINE, UNASSIGNED }

data class WorkerDirectoryState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val error: String? = null,
    val noSite: Boolean = false,
    val all: List<WorkerLive> = emptyList(),
    val query: String = "",
    val filter: WorkerFilter = WorkerFilter.ALL,
) {
    private fun matchesFilter(live: WorkerLive, f: WorkerFilter): Boolean = when (f) {
        WorkerFilter.ALL -> true
        WorkerFilter.ACTIVE -> live.status != SafetyStatus.OFFLINE
        WorkerFilter.WARNING -> live.status == SafetyStatus.WARNING
        WorkerFilter.DANGER -> live.status == SafetyStatus.DANGER || live.status == SafetyStatus.EMERGENCY
        WorkerFilter.OFFLINE -> live.status == SafetyStatus.OFFLINE
        WorkerFilter.UNASSIGNED -> live.worker.assignedVestId.isNullOrBlank()
    }

    /** Count shown on each filter chip so the roster's shape is readable at a glance. */
    fun countFor(f: WorkerFilter): Int = all.count { matchesFilter(it, f) }

    val visible: List<WorkerLive>
        get() = all
            .filter { matchesFilter(it, filter) }
            .filter { live ->
                val q = query.trim().lowercase()
                q.isEmpty() ||
                    live.worker.fullName.lowercase().contains(q) ||
                    live.worker.workerId.lowercase().contains(q)
            }
}

data class BulkImportState(
    val importing: Boolean = false,
    val createdCount: Int = 0,
    val failedCount: Int = 0,
    val errors: List<String> = emptyList(),
    val summaryMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorkerDirectoryViewModel @Inject constructor(
    private val workerRepository: WorkerRepository,
    private val monitoringRepository: MonitoringRepository,
    private val settingsRepository: SettingsRepository,
    private val alertRepository: AlertRepository,
    private val auth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
) : ViewModel() {

    private val scope = MutableStateFlow<Pair<String?, String?>?>(null) // contractorId, siteId
    private val refreshTrigger = MutableStateFlow(0L)
    private val _refreshing = MutableStateFlow(false)
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(WorkerFilter.ALL)
    private val _bulkImport = MutableStateFlow(BulkImportState())
    val bulkImportState: StateFlow<BulkImportState> = _bulkImport.asStateFlow()
    private var started = false

    fun clearBulkImportState() {
        _bulkImport.value = BulkImportState()
    }

    fun bulkCreateWorkers(rows: List<BulkWorkerRow>, user: User) {
        if (rows.isEmpty() || _bulkImport.value.importing) return
        _bulkImport.value = BulkImportState(importing = true)
        viewModelScope.launch {
            var resolvedContractor = user.contractorId?.takeIf { it.isNotBlank() }
            var resolvedSite = user.siteId?.takeIf { it.isNotBlank() }
            var resolvedOrg: String? = null

            val uid = auth.currentUser?.uid ?: user.uid
            if (uid.isNotBlank()) {
                val snap = runCatching { firestore.collection("users").document(uid).get().await() }.getOrNull()
                if (resolvedContractor == null) {
                    resolvedContractor = snap?.getString("contractorId")?.takeIf { it.isNotBlank() }
                }
                if (resolvedSite == null) {
                    resolvedSite = snap?.getString("siteId")?.takeIf { it.isNotBlank() }
                }
                resolvedOrg = snap?.getString("organizationId")?.takeIf { it.isNotBlank() }
            }

            if (resolvedSite.isNullOrBlank()) {
                _bulkImport.value = BulkImportState(
                    importing = false,
                    failedCount = rows.size,
                    errors = listOf("You are not assigned to a project site yet."),
                )
                return@launch
            }

            // Compute highest existing WRK-### number across visible workers so IDs stay sequential.
            val existing = (workerRepository.observeWorkers(resolvedContractor, resolvedSite).first() as? Outcome.Success)
                ?.data.orEmpty()
            var nextNum = (existing
                .mapNotNull { Regex("WRK-(\\d+)").find(it.workerId)?.groupValues?.get(1)?.toIntOrNull() }
                .maxOrNull() ?: 0) + 1

            var created = 0
            val errors = mutableListOf<String>()

            for (row in rows) {
                var savedRow = false
                var attempts = 0
                while (!savedRow && attempts < 30) {
                    attempts++
                    val candidateId = "WRK-%03d".format(nextNum)
                    val worker = Worker(
                        workerId = candidateId,
                        firstName = row.firstName,
                        middleName = row.middleName,
                        lastName = row.lastName,
                        phone = row.phone,
                        birthday = row.birthday,
                        age = row.age,
                        floorNumber = row.floorNumber,
                        jobPosition = row.jobPosition,
                        contractorId = resolvedContractor,
                        organizationId = resolvedOrg,
                        siteId = resolvedSite,
                        createdBy = uid,
                        assignedVestId = null,
                        currentStatus = SafetyStatus.OFFLINE,
                        active = true,
                    )
                    when (val result = workerRepository.addWorker(worker)) {
                        is Outcome.Success -> {
                            created++
                            nextNum++
                            savedRow = true
                        }
                        is Outcome.Failure -> {
                            val msg = result.error.message
                            if (result.error is AppError.Validation && msg.contains("already exists", ignoreCase = true)) {
                                nextNum++
                            } else {
                                errors += "Row ${row.rowNumber} (${row.displayName}): $msg"
                                break
                            }
                        }
                    }
                }
                if (!savedRow && attempts >= 30) {
                    errors += "Row ${row.rowNumber} (${row.displayName}): Could not assign a unique Worker ID."
                }
            }

            val summary = when {
                created > 0 && errors.isEmpty() ->
                    "Successfully created $created worker${if (created == 1) "" else "s"}."
                created > 0 && errors.isNotEmpty() ->
                    "Created $created worker${if (created == 1) "" else "s"}, ${errors.size} failed."
                else -> null
            }

            _bulkImport.value = BulkImportState(
                importing = false,
                createdCount = created,
                failedCount = errors.size,
                errors = errors,
                summaryMessage = summary,
            )
        }
    }

    fun start(contractorId: String?, siteId: String?) {
        if (started) return
        started = true
        scope.value = contractorId to siteId
    }

    fun onQuery(value: String) { query.value = value }
    fun onFilter(value: WorkerFilter) { filter.value = value }

    fun deleteWorker(workerId: String) {
        viewModelScope.launch {
            workerRepository.deleteWorker(workerId)
        }
    }

    fun refreshReadings() {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            try {
                monitoringRepository.refreshReadings()
            } catch (_: Exception) {}
            refreshTrigger.value = System.currentTimeMillis()
            delay(600)
            _refreshing.value = false
        }
    }

    val state: StateFlow<WorkerDirectoryState> = combine(
        scope,
        refreshTrigger,
        _refreshing,
    ) { s, _, isRefreshing ->
        s to isRefreshing
    }.flatMapLatest { (s, isRefreshing) ->
        if (s == null) return@flatMapLatest flowOf(WorkerDirectoryState(refreshing = isRefreshing))
        val (contractorId, siteId) = s
        workerRepository.observeWorkers(contractorId, siteId).flatMapLatest { outcome ->
            when (outcome) {
                is Outcome.Failure -> flowOf(WorkerDirectoryState(loading = false, error = outcome.error.message, refreshing = isRefreshing))
                is Outcome.Success -> {
                    val workers = outcome.data
                    if (contractorId == null && siteId.isNullOrBlank() && workers.isEmpty()) {
                        return@flatMapLatest flowOf(WorkerDirectoryState(loading = false, noSite = true, refreshing = isRefreshing))
                    }
                    val alertsFlow = if (contractorId != null) {
                        alertRepository.observeContractorActiveAlerts(contractorId)
                    } else {
                        alertRepository.observeActiveAlerts(siteId)
                    }
                    val filterAndClockFlow = combine(
                        query,
                        filter,
                        flow {
                            while (true) {
                                emit(System.currentTimeMillis())
                                delay(2_000L)
                            }
                        },
                    ) { q, f, now -> Triple(q, f, now) }

                    combine(
                        monitoringRepository.observeReadings(workers.map { it.workerId }),
                        settingsRepository.observeThresholds(),
                        alertsFlow,
                        filterAndClockFlow,
                    ) { readings, thresholds, alertsOutcome, (q, f, now) ->
                        val engine = SafetyStatusEngine(thresholds)
                        val myWorkerIds = workers.map { it.workerId }.toSet()
                        val alerts = (alertsOutcome as? Outcome.Success)?.data.orEmpty()
                            .filter { it.workerId in myWorkerIds }
                        val live = workers.map { w ->
                            val r = readings[w.workerId]
                            val age = w.effectiveAge
                            WorkerLive(
                                worker = w,
                                reading = r,
                                status = engine.evaluate(r, alerts, w.workerId, now, age),
                                stale = engine.isStale(r, now),
                                hrStatus = engine.evaluateHeartRate(r?.heartRate, age),
                                tempStatus = engine.evaluateTemperature(r?.temperature, age),
                            )
                        }.sortedBy { it.worker.fullName }
                        WorkerDirectoryState(loading = false, refreshing = isRefreshing, all = live, query = q, filter = f)
                    }
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkerDirectoryState())
}
