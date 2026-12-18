package com.jtexpress.bevest.ui.contractor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jtexpress.bevest.domain.model.ProjectSite
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.domain.model.Worker
import com.jtexpress.bevest.domain.repository.ProjectRepository
import com.jtexpress.bevest.domain.repository.SiteDetails
import com.jtexpress.bevest.domain.repository.SystemRepository
import com.jtexpress.bevest.domain.repository.UserRepository
import com.jtexpress.bevest.domain.repository.WorkerRepository
import com.jtexpress.bevest.utils.Outcome
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeParseException
import javax.inject.Inject

// ---------------- Site list ----------------

data class SitesState(
    val loading: Boolean = true,
    val error: String? = null,
    val sites: List<ProjectSite> = emptyList(),
    val ssos: List<User> = emptyList(),
    val workers: List<Worker> = emptyList(),
    val deleting: Boolean = false,
    val message: String? = null,
) {
    fun ssosOn(site: ProjectSite) = ssos.filter { it.siteId == site.projectId }
    fun workersOn(site: ProjectSite) = workers.filter { it.siteId == site.projectId }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ContractorSitesViewModel @Inject constructor(
    private val projectRepository: ProjectRepository,
    private val systemRepository: SystemRepository,
    userRepository: UserRepository,
    workerRepository: WorkerRepository,
) : ViewModel() {

    private val contractorId = MutableStateFlow<String?>(null)
    private val ui = MutableStateFlow(SitesState())

    fun start(id: String) { if (contractorId.value == null) contractorId.value = id }

    val state: StateFlow<SitesState> = contractorId.flatMapLatest { id ->
        if (id == null) return@flatMapLatest flowOf(SitesState())
        combine(
            projectRepository.observeProjects(id),
            userRepository.observeSsos(id),
            workerRepository.observeWorkers(contractorId = id, siteId = null),
            ui,
        ) { sitesOutcome, ssosOutcome, workersOutcome, u ->
            when (sitesOutcome) {
                is Outcome.Failure -> u.copy(loading = false, error = sitesOutcome.error.message)
                is Outcome.Success -> u.copy(
                    loading = false,
                    error = null,
                    sites = sitesOutcome.data,
                    ssos = (ssosOutcome as? Outcome.Success)?.data.orEmpty(),
                    workers = (workersOutcome as? Outcome.Success)?.data.orEmpty(),
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SitesState())

    fun delete(site: ProjectSite, actorId: String) {
        val id = contractorId.value ?: return
        if (ui.value.deleting) return
        ui.update { it.copy(deleting = true, message = null) }
        viewModelScope.launch {
            when (val r = projectRepository.deleteProject(site.projectId, id)) {
                is Outcome.Success -> {
                    systemRepository.logActivity(
                        "Contractor deleted project site: ${site.name} (${site.projectId})",
                        actorId,
                        site.organizationId,
                    )
                    ui.update { it.copy(deleting = false, message = "Project site \"${site.name}\" deleted.") }
                }
                is Outcome.Failure -> ui.update { it.copy(deleting = false, message = r.error.message) }
            }
        }
    }

    fun clearMessage() = ui.update { it.copy(message = null) }
}

// ---------------- Site form (create / edit) ----------------

data class SiteFormState(
    val loading: Boolean = false,
    /** Null when creating a new site. */
    val siteId: String? = null,
    val name: String = "",
    val address: String = "",
    val startDate: String = "",
    val durationMonths: String = "",
    val organizationId: String? = null,
    val errors: Map<String, String> = emptyMap(),
    val saving: Boolean = false,
    val saved: Boolean = false,
    val formError: String? = null,
) {
    val isEditing get() = siteId != null
}

/** Checks the form the way the web's site modal does; returns field → message. */
fun validateSite(name: String, startDate: String, durationMonths: String): Map<String, String> = buildMap {
    if (name.isBlank()) put("name", "Enter a site name")
    if (startDate.isNotBlank()) {
        try {
            LocalDate.parse(startDate.trim())
        } catch (_: DateTimeParseException) {
            put("startDate", "Use the format YYYY-MM-DD, e.g. 2026-12-31")
        }
    }
    if (durationMonths.isNotBlank()) {
        val months = durationMonths.trim().toIntOrNull()
        if (months == null || months !in 1..240) put("durationMonths", "Enter a number of months from 1 to 240")
    }
}

@HiltViewModel
class SiteFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val projectRepository: ProjectRepository,
    private val systemRepository: SystemRepository,
) : ViewModel() {

    private val editId: String? = savedStateHandle.get<String>("siteId")?.takeIf { it.isNotBlank() && it != NEW }

    private val _state = MutableStateFlow(SiteFormState(loading = editId != null, siteId = editId))
    val state: StateFlow<SiteFormState> = _state.asStateFlow()

    init {
        if (editId != null) {
            viewModelScope.launch {
                when (val r = projectRepository.getProject(editId)) {
                    is Outcome.Success -> _state.update {
                        it.copy(
                            loading = false,
                            name = r.data.name,
                            address = r.data.location,
                            startDate = r.data.startDate.orEmpty(),
                            durationMonths = r.data.durationMonths?.toString().orEmpty(),
                            organizationId = r.data.organizationId,
                        )
                    }
                    is Outcome.Failure -> _state.update { it.copy(loading = false, formError = r.error.message) }
                }
            }
        }
    }

    fun update(field: String, value: String) = _state.update {
        when (field) {
            "name" -> it.copy(name = value)
            "address" -> it.copy(address = value)
            "startDate" -> it.copy(startDate = value)
            "durationMonths" -> it.copy(durationMonths = value.filter(Char::isDigit).take(3))
            else -> it
        }.copy(errors = it.errors - field, formError = null)
    }

    fun save(contractorId: String, actorId: String) {
        val s = _state.value
        if (s.saving) return
        val errors = validateSite(s.name, s.startDate, s.durationMonths)
        if (errors.isNotEmpty()) { _state.update { it.copy(errors = errors) }; return }
        val details = SiteDetails(
            name = s.name.trim(),
            address = s.address.trim(),
            startDate = s.startDate.trim(),
            durationMonths = s.durationMonths.trim().toIntOrNull(),
        )
        _state.update { it.copy(saving = true, formError = null) }
        viewModelScope.launch {
            val siteId = s.siteId
            val result: Outcome<String> = if (siteId != null) {
                when (val r = projectRepository.updateProject(siteId, details)) {
                    is Outcome.Success -> Outcome.Success(siteId)
                    is Outcome.Failure -> r
                }
            } else {
                projectRepository.createProject(contractorId, details)
            }
            when (result) {
                is Outcome.Success -> {
                    systemRepository.logActivity(
                        "Contractor ${if (siteId != null) "updated" else "created"} project site: " +
                            "${details.name} (${result.data})",
                        actorId,
                        s.organizationId,
                    )
                    _state.update { it.copy(saving = false, saved = true) }
                }
                is Outcome.Failure -> _state.update { it.copy(saving = false, formError = result.error.message) }
            }
        }
    }

    companion object {
        /** Route argument for "create a new site". */
        const val NEW = "new"
    }
}
