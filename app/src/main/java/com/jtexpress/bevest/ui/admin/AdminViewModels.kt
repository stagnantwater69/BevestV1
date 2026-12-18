package com.jtexpress.bevest.ui.admin

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.domain.model.UserRole
import com.jtexpress.bevest.domain.model.Vest
import com.jtexpress.bevest.domain.model.VestStatus
import com.jtexpress.bevest.domain.repository.AccountRepository
import com.jtexpress.bevest.domain.repository.ActivityEntry
import com.jtexpress.bevest.domain.repository.AuthRepository
import com.jtexpress.bevest.domain.repository.SettingsRepository
import com.jtexpress.bevest.domain.repository.SystemRepository
import com.jtexpress.bevest.domain.repository.UserRepository
import com.jtexpress.bevest.domain.repository.VestRepository
import com.jtexpress.bevest.domain.repository.WorkerRepository
import com.jtexpress.bevest.utils.Outcome
import com.jtexpress.bevest.utils.Validators
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.jtexpress.bevest.utils.TempPassword
import javax.inject.Inject

data class AdminDashboardState(
    val loading: Boolean = true,
    val contractors: Int = 0,
    val ssos: Int = 0,
    val workers: Int = 0,
    val vests: Int = 0,
    val activeVests: Int = 0,
    val offlineVests: Int = 0,
    val maintenanceMode: Boolean = false,
    val recentActivity: List<ActivityEntry> = emptyList(),
)

@HiltViewModel
class AdminDashboardViewModel @Inject constructor(
    userRepository: UserRepository,
    workerRepository: WorkerRepository,
    vestRepository: VestRepository,
    settingsRepository: SettingsRepository,
    systemRepository: SystemRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val currentUid = authRepository.currentUserId()

    private val allUsersFlow = userRepository.observeAllUsers()

    // Counted from every account rather than a per-role query: the role field is matched
    // case-insensitively, so accounts written as "Contractor" by the web are counted too.
    private val people = combine(
        allUsersFlow,
        workerRepository.observeWorkers(null, null),
    ) { usersOutcome, workers ->
        val allUsers = (usersOutcome as? Outcome.Success)?.data.orEmpty()
        val myOrgId = currentUid?.let { uid -> allUsers.firstOrNull { it.uid == uid }?.organizationId }
        val users = if (myOrgId != null) allUsers.filter { it.organizationId == myOrgId } else allUsers
        val workerList = (workers as? Outcome.Success)?.data.orEmpty().let { list ->
            if (myOrgId != null) list.filter { it.organizationId == myOrgId } else list
        }
        Triple(
            users.count { it.role == UserRole.CONTRACTOR },
            users.count { it.role == UserRole.SSO },
            workerList.size,
        )
    }

    private val system = combine(
        vestRepository.observeVests(),
        settingsRepository.observeMaintenanceMode(),
        systemRepository.observeActivity(200),
        allUsersFlow,
    ) { vestsOutcome, maintenance, activityOutcome, usersOutcome ->
        val allUsers = (usersOutcome as? Outcome.Success)?.data.orEmpty()
        val myOrgId = currentUid?.let { uid -> allUsers.firstOrNull { it.uid == uid }?.organizationId }
        val vests = (vestsOutcome as? Outcome.Success)?.data.orEmpty().let { list ->
            if (myOrgId != null) list.filter { it.organizationId == myOrgId } else list
        }
        val activity = filterCompanyActivity((activityOutcome as? Outcome.Success)?.data.orEmpty(), myOrgId, allUsers)
        Triple(vests, maintenance, activity)
    }

    val state: StateFlow<AdminDashboardState> = combine(people, system) { (contractors, ssos, workers), (vests, maintenance, activity) ->
        AdminDashboardState(
            loading = false,
            contractors = contractors,
            ssos = ssos,
            workers = workers,
            vests = vests.size,
            activeVests = vests.count { it.status == VestStatus.ACTIVE || it.status == VestStatus.ASSIGNED },
            offlineVests = vests.count { it.status == VestStatus.OFFLINE },
            maintenanceMode = maintenance,
            recentActivity = activity,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdminDashboardState())
}

/**
 * The accounts an admin manages, as on the web: Contractors and Site Safety Officers
 * (not themselves or other admins), and only in the admin's construction company when
 * they belong to one.
 */
fun manageableUsers(all: List<User>, adminUid: String?): List<User> {
    val orgId = adminUid?.let { uid -> all.firstOrNull { it.uid == uid }?.organizationId }
    return all.filter { u ->
        u.uid != adminUid &&
            (u.role == UserRole.CONTRACTOR || u.role == UserRole.SSO) &&
            (orgId == null || u.organizationId == orgId)
    }
}

/** Role filter keys for the user list; [ALL_ROLES] shows everyone. */
const val ALL_ROLES = "ALL"

data class UserListState(
    val loading: Boolean = true,
    val error: String? = null,
    val all: List<User> = emptyList(),
    val query: String = "",
    val roleFilter: String = ALL_ROLES,
    val sortAscending: Boolean = true,
) {
    val visible: List<User>
        get() {
            val q = query.trim().lowercase()
            val filtered = all.filter { u ->
                (roleFilter == ALL_ROLES || u.role.name == roleFilter) &&
                    (q.isEmpty() || u.fullName.lowercase().contains(q) || u.email.lowercase().contains(q))
            }
            val sorted = filtered.sortedBy { it.fullName.lowercase() }
            return if (sortAscending) sorted else sorted.reversed()
        }

    val activeCount get() = all.count { it.active }

    fun count(role: UserRole) = all.count { it.role == role }
}

/** User Management: every account in one list, mirroring the web admin. */
@HiltViewModel
class AdminUsersViewModel @Inject constructor(
    userRepository: UserRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val currentUid = authRepository.currentUserId()
    private val controls = MutableStateFlow(UserListState())

    val state: StateFlow<UserListState> = combine(
        userRepository.observeAllUsers(),
        controls,
    ) { outcome, c ->
        when (outcome) {
            is Outcome.Success -> c.copy(loading = false, error = null, all = manageableUsers(outcome.data, currentUid))
            is Outcome.Failure -> c.copy(loading = false, error = outcome.error.message)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserListState())

    fun setQuery(value: String) = controls.update { it.copy(query = value) }

    fun setRoleFilter(key: String) = controls.update { it.copy(roleFilter = key) }

    fun toggleSort() = controls.update { it.copy(sortAscending = !it.sortAscending) }
}

data class UserEditForm(
    val firstName: String,
    val middleName: String,
    val lastName: String,
    val suffix: String,
    val phone: String,
    val errors: Map<String, String> = emptyMap(),
    val saving: Boolean = false,
    val formError: String? = null,
)

data class UserDetailState(
    val loading: Boolean = true,
    val error: String? = null,
    val user: User? = null,
    val message: String? = null,
    val edit: UserEditForm? = null,
    val sendingReset: Boolean = false,
)

@HiltViewModel
class AdminUserDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val userRepository: UserRepository,
    private val systemRepository: SystemRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val uid: String = savedStateHandle.get<String>("uid").orEmpty()
    private val message = MutableStateFlow<String?>(null)
    private val edit = MutableStateFlow<UserEditForm?>(null)
    private val sendingReset = MutableStateFlow(false)

    val state: StateFlow<UserDetailState> = combine(
        userRepository.observeUser(uid),
        message,
        edit,
        sendingReset,
    ) { outcome, msg, form, resetting ->
        when (outcome) {
            is Outcome.Success -> UserDetailState(
                loading = false,
                user = outcome.data,
                message = msg,
                edit = form,
                sendingReset = resetting,
            )
            is Outcome.Failure -> UserDetailState(loading = false, error = outcome.error.message)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserDetailState())

    fun startEdit() {
        val u = state.value.user ?: return
        message.value = null
        edit.value = UserEditForm(u.firstName, u.middleName, u.lastName, u.suffix, u.phone)
    }

    fun cancelEdit() { edit.value = null }

    fun updateEdit(field: String, value: String) = edit.update { f ->
        f ?: return@update null
        when (field) {
            "firstName" -> f.copy(firstName = value)
            "middleName" -> f.copy(middleName = value)
            "lastName" -> f.copy(lastName = value)
            "suffix" -> f.copy(suffix = value)
            "phone" -> f.copy(phone = value)
            else -> f
        }.copy(errors = f.errors - field, formError = null)
    }

    fun saveEdit(actorId: String) {
        val f = edit.value ?: return
        if (f.saving) return
        val phone = Validators.formatPhoneWithCountryCode(f.phone)
        val errors = buildMap {
            Validators.required(f.firstName, "First name")?.let { put("firstName", it) }
            Validators.required(f.lastName, "Last name")?.let { put("lastName", it) }
            Validators.phone(phone, required = false)?.let { put("phone", it) }
        }
        if (errors.isNotEmpty()) { edit.value = f.copy(errors = errors); return }
        edit.value = f.copy(saving = true, formError = null)
        viewModelScope.launch {
            when (val r = userRepository.updateUserDetails(uid, f.firstName, f.middleName, f.lastName, f.suffix, phone)) {
                is Outcome.Success -> {
                    val email = state.value.user?.email ?: uid
                    systemRepository.logActivity(
                        "Updated profile details for ${f.firstName.trim()} ${f.lastName.trim()} ($email)", actorId,
                    )
                    edit.value = null
                    message.value = "Profile updated."
                }
                is Outcome.Failure -> edit.value = f.copy(saving = false, formError = r.error.message)
            }
        }
    }

    /** Emails the user a link to set a new password, as the web admin's "Send reset" does. */
    fun sendPasswordReset(actorId: String) {
        val email = state.value.user?.email?.trim().orEmpty()
        if (email.isEmpty() || sendingReset.value) return
        sendingReset.value = true
        viewModelScope.launch {
            message.value = when (val r = authRepository.sendPasswordReset(email)) {
                is Outcome.Success -> {
                    systemRepository.logActivity("Sent password reset email to $email", actorId)
                    "Password reset link sent to $email."
                }
                is Outcome.Failure -> r.error.message
            }
            sendingReset.value = false
        }
    }

    fun setActive(active: Boolean, actorId: String) {
        val email = state.value.user?.email ?: uid
        viewModelScope.launch {
            when (val r = userRepository.setActive(uid, active)) {
                is Outcome.Success -> {
                    message.value = if (active) "Account enabled." else "Account disabled."
                    systemRepository.logActivity(
                        "Account $email ${if (active) "enabled" else "disabled"}", actorId,
                    )
                }
                is Outcome.Failure -> message.value = r.error.message
            }
        }
    }
}

data class AddUserState(
    val firstName: String = "",
    val middleName: String = "",
    val lastName: String = "",
    val suffix: String = "",
    val email: String = "",
    val phone: String = "",
    /** Admins create Contractor accounts only, as on the web; Contractors add their SSOs. */
    val role: UserRole = UserRole.CONTRACTOR,
    /** The contractor an SSO reports to; only used when [role] is SSO. */
    val contractorId: String? = null,
    val contractors: List<User> = emptyList(),
    val tempPassword: String = "",
    val errors: Map<String, String> = emptyMap(),
    val submitting: Boolean = false,
    val created: Boolean = false,
    val formError: String? = null,
)

/** "Register new contractor" — the same account the web admin creates. */
@HiltViewModel
class AddUserViewModel @Inject constructor(
    userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val systemRepository: SystemRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AddUserState())

    val state: StateFlow<AddUserState> = combine(
        _state,
        userRepository.observeAllUsers(),
    ) { s, outcome ->
        val contractors = (outcome as? Outcome.Success)?.data.orEmpty()
            .filter { it.role == UserRole.CONTRACTOR && it.active }
            .sortedBy { it.fullName.lowercase() }
        s.copy(contractors = contractors)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AddUserState())

    fun update(field: String, value: String) = _state.update {
        val next = when (field) {
            "firstName" -> it.copy(firstName = value)
            "middleName" -> it.copy(middleName = value)
            "lastName" -> it.copy(lastName = value)
            "suffix" -> it.copy(suffix = value)
            "email" -> it.copy(email = value)
            "phone" -> it.copy(phone = value)
            "tempPassword" -> it.copy(tempPassword = value)
            else -> it
        }
        val nextErrors = if (field == "email") {
            val err = if (value.isNotBlank()) Validators.email(value) else null
            if (err != null) it.errors + ("email" to err) else it.errors - "email"
        } else {
            it.errors - field
        }
        next.copy(errors = nextErrors, formError = null)
    }

    fun setRole(role: UserRole) = _state.update {
        it.copy(role = role, errors = it.errors - "role" - "contractorId", formError = null)
    }

    fun setContractor(id: String) = _state.update {
        it.copy(contractorId = id, errors = it.errors - "contractorId", formError = null)
    }

    fun generatePassword() = _state.update {
        it.copy(tempPassword = TempPassword.generate("BV"), errors = it.errors - "tempPassword")
    }

    fun submit(actorId: String) {
        val s = state.value
        val formattedPhone = Validators.formatPhoneWithCountryCode(s.phone)
        val errors = buildMap {
            Validators.required(s.firstName, "First name")?.let { put("firstName", it) }
            Validators.required(s.lastName, "Last name")?.let { put("lastName", it) }
            Validators.email(s.email)?.let { put("email", it) }
            Validators.phone(formattedPhone, required = true)?.let { put("phone", it) }
            Validators.password(s.tempPassword)?.let { put("tempPassword", it) }
        }
        if (errors.isNotEmpty()) { _state.update { it.copy(errors = errors) }; return }
        _state.update { it.copy(submitting = true, formError = null) }
        viewModelScope.launch {
            val result = accountRepository.createUser(
                email = s.email,
                tempPassword = s.tempPassword,
                firstName = s.firstName,
                middleName = s.middleName,
                lastName = s.lastName,
                suffix = s.suffix,
                phone = formattedPhone,
                role = UserRole.CONTRACTOR,
                contractorId = null,
                siteId = null,
                organizationFromUid = actorId,
            )
            when (result) {
                is Outcome.Success -> {
                    systemRepository.logActivity("Contractor account created for ${s.email.trim()}", actorId)
                    _state.update { it.copy(submitting = false, created = true) }
                }
                is Outcome.Failure -> _state.update { it.copy(submitting = false, formError = result.error.message) }
            }
        }
    }
}

data class AdminSystemState(
    val loading: Boolean = true,
    val vests: List<Vest> = emptyList(),
    val maintenanceMode: Boolean = false,
    val message: String? = null,
) {
    val total get() = vests.size
    val active get() = vests.count { it.status == VestStatus.ACTIVE || it.status == VestStatus.ASSIGNED }
    val available get() = vests.count { it.status == VestStatus.AVAILABLE }
    val offline get() = vests.count { it.status == VestStatus.OFFLINE }
    val maintenance get() = vests.count { it.status == VestStatus.MAINTENANCE }
}

@HiltViewModel
class AdminSystemViewModel @Inject constructor(
    private val vestRepository: VestRepository,
    private val settingsRepository: SettingsRepository,
    private val systemRepository: SystemRepository,
    userRepository: UserRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)
    private val currentUid = authRepository.currentUserId()

    val state: StateFlow<AdminSystemState> = combine(
        vestRepository.observeVests(),
        settingsRepository.observeMaintenanceMode(),
        message,
        userRepository.observeAllUsers(),
    ) { vestsOutcome, maintenance, msg, usersOutcome ->
        val users = (usersOutcome as? Outcome.Success)?.data.orEmpty()
        val orgId = currentUid?.let { uid -> users.firstOrNull { it.uid == uid }?.organizationId }
        AdminSystemState(
            loading = false,
            vests = companyVests((vestsOutcome as? Outcome.Success)?.data.orEmpty(), orgId),
            maintenanceMode = maintenance,
            message = msg,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdminSystemState())

    /** Admin override: frees a vest from its worker so an SSO can pair it again. */
    fun unassign(vest: Vest, actorId: String) {
        viewModelScope.launch {
            message.value = when (val r = vestRepository.unassignVest(vest.vestId, actorId)) {
                is Outcome.Success -> {
                    systemRepository.logActivity("Unassigned vest: ${vest.vestId}", actorId)
                    "Vest ${vest.vestId} is unassigned and available for pairing."
                }
                is Outcome.Failure -> r.error.message
            }
        }
    }

    fun delete(vest: Vest, actorId: String) {
        viewModelScope.launch {
            message.value = when (val r = vestRepository.deleteVest(vest.vestId)) {
                is Outcome.Success -> {
                    systemRepository.logActivity("Permanently deleted vest: ${vest.vestId} and removed all remnants", actorId)
                    "Vest ${vest.vestId} was deleted."
                }
                is Outcome.Failure -> r.error.message
            }
        }
    }

    fun setMaintenance(enabled: Boolean, actorId: String) {
        viewModelScope.launch {
            when (val r = settingsRepository.setMaintenanceMode(enabled)) {
                is Outcome.Success -> {
                    message.value = if (enabled) "Maintenance mode on." else "Maintenance mode off."
                    systemRepository.logActivity("Maintenance mode ${if (enabled) "enabled" else "disabled"}", actorId)
                }
                is Outcome.Failure -> message.value = r.error.message
            }
        }
    }
}

/**
 * The vests an admin sees, as on the web: only ones claimed into a company directory
 * (never unclaimed developer stock), and only their own company's when they have one.
 */
fun companyVests(all: List<Vest>, orgId: String?): List<Vest> =
    all.filter { it.inCompanyDirectory && (orgId == null || it.organizationId == orgId) }
        .sortedBy { it.vestId }

data class ActivityState(
    val loading: Boolean = true,
    val error: String? = null,
    val entries: List<ActivityEntry> = emptyList(),
)

private fun filterCompanyActivity(
    entries: List<ActivityEntry>,
    myOrgId: String?,
    allUsers: List<User>,
): List<ActivityEntry> {
    val orgByActor = buildMap {
        allUsers.forEach { u ->
            put(u.uid.lowercase(), u.organizationId)
            if (u.email.isNotBlank()) put(u.email.trim().lowercase(), u.organizationId)
        }
    }
    return entries.filter { entry ->
        val msgLower = entry.message.lowercase()
        val actorLower = entry.actorId.trim().lowercase()
        if (msgLower.contains("developer") || actorLower.contains("developer")) return@filter false
        if (myOrgId == null) return@filter true
        if (!entry.organizationId.isNullOrBlank()) {
            entry.organizationId == myOrgId
        } else {
            orgByActor[actorLower] == myOrgId
        }
    }
}

@HiltViewModel
class AdminActivityViewModel @Inject constructor(
    systemRepository: SystemRepository,
    userRepository: UserRepository,
    authRepository: AuthRepository,
) : ViewModel() {
    private val currentUid = authRepository.currentUserId()

    val state: StateFlow<ActivityState> =
        combine(
            systemRepository.observeActivity(200),
            userRepository.observeAllUsers(),
        ) { outcome, usersOutcome ->
            val allUsers = (usersOutcome as? Outcome.Success)?.data.orEmpty()
            val myOrgId = currentUid?.let { uid -> allUsers.firstOrNull { it.uid == uid }?.organizationId }
            when (outcome) {
                is Outcome.Success -> ActivityState(
                    loading = false,
                    entries = filterCompanyActivity(outcome.data, myOrgId, allUsers),
                )
                is Outcome.Failure -> ActivityState(loading = false, error = outcome.error.message)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivityState())
}
