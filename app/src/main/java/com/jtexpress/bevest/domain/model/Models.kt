package com.jtexpress.bevest.domain.model

import java.util.Calendar

/**
 * Domain models — clean Kotlin types used by the UI and business logic.
 * Firebase DTOs and their mappers live in the data layer, not here.
 */

fun calculateAgeFromBirthdate(birthdate: String?): Int? {
    val raw = birthdate?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val parts = raw.split("-", "/")
    if (parts.size != 3) return null
    val (year, month, day) = if (parts[0].length == 4) {
        Triple(parts[0].toIntOrNull(), parts[1].toIntOrNull(), parts[2].toIntOrNull())
    } else if (parts[2].length == 4) {
        Triple(parts[2].toIntOrNull(), parts[0].toIntOrNull(), parts[1].toIntOrNull())
    } else {
        return null
    }
    if (year == null || month == null || day == null) return null
    if (year < 1900 || month !in 1..12 || day !in 1..31) return null

    val today = Calendar.getInstance()
    val currentYear = today.get(Calendar.YEAR)
    val currentMonth = today.get(Calendar.MONTH) + 1
    val currentDay = today.get(Calendar.DAY_OF_MONTH)

    var age = currentYear - year
    if (currentMonth < month || (currentMonth == month && currentDay < day)) {
        age -= 1
    }
    return age.takeIf { it in 0..120 }
}

data class User(
    val uid: String = "",
    val firstName: String = "",
    val middleName: String = "",
    val lastName: String = "",
    val suffix: String = "",
    val email: String = "",
    val phone: String = "",
    val role: UserRole = UserRole.UNKNOWN,
    val contractorId: String? = null,
    val organizationId: String? = null,
    val siteId: String? = null,
    val active: Boolean = true,
    /** Contractors only; null means no plan chosen yet. */
    val subscription: Subscription? = null,
    /** Signed up with a temporary password that hasn't been replaced yet. */
    val mustChangePassword: Boolean = false,
) {
    val fullName: String get() = listOf(firstName, middleName, lastName, suffix).filter { it.isNotBlank() }.joinToString(" ")
    val formalFullName: String get() {
        val f = firstName.trim()
        val l = lastName.trim()
        val m = middleName.trim()
        val s = suffix.trim()
        if (f.isEmpty() && l.isEmpty()) return email.trim()
        val middleInitial = m.firstOrNull()?.let { "${it.uppercaseChar()}." } ?: ""
        val tail = listOf(f, middleInitial, s).filter { it.isNotEmpty() }.joinToString(" ")
        return listOf(l, tail).filter { it.isNotEmpty() }.joinToString(", ")
    }
}

val WORKER_JOB_POSITIONS = listOf(
    "General Laborer",
    "Carpenter",
    "Electrician",
    "Mason",
    "Plumber",
    "Welder",
    "Steelman / Rebar Worker",
    "Painter",
    "Heavy Equipment Operator",
    "Scaffolder",
    "Foreman",
    "Site Engineer",
    "Safety Assistant",
    "Other",
)

data class Worker(
    val workerId: String = "",
    val firstName: String = "",
    val middleName: String = "",
    val lastName: String = "",
    val phone: String = "",
    val birthday: String? = null,
    val age: Int? = null,
    val floorNumber: String? = null,
    val jobPosition: String? = null,
    val photoUrl: String? = null,
    val contractorId: String? = null,
    val organizationId: String? = null,
    val siteId: String? = null,
    val createdBy: String? = null,
    val assignedVestId: String? = null,
    val currentStatus: SafetyStatus = SafetyStatus.OFFLINE,
    val active: Boolean = true,
) {
    val fullName: String get() = listOf(firstName, middleName, lastName).filter { it.isNotBlank() }.joinToString(" ")
    val effectiveAge: Int? get() = age ?: calculateAgeFromBirthdate(birthday)
}

data class Vest(
    val vestId: String = "",
    val assignedWorkerId: String? = null,
    val status: VestStatus = VestStatus.AVAILABLE,
    val batteryPercent: Int? = null,
    val online: Boolean = false,
    val lastSeen: Long? = null,
    val inCompanyDirectory: Boolean = false,
    val companyId: String? = null,
    val organizationId: String? = null,
    val siteId: String? = null,
    val addedBySsoUid: String? = null,
    val macAddress: String? = null,
    val serialNumber: String? = null,
    val wifiSsid: String? = null,
    val wifiRssi: Int? = null,
)

data class SensorReading(
    val workerId: String = "",
    val vestId: String = "",
    val heartRate: Int? = null,
    val hrContact: Boolean? = null,
    val temperature: Double? = null,
    val motionState: MotionState = MotionState.UNKNOWN,
    val fallDetected: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val gpsFixed: Boolean = false,
    val locationSource: String? = null,
    val locationAccuracyM: Double? = null,
    val batteryPercent: Int? = null,
    val wifiRssi: Int? = null,
    val safetyResponse: SafetyResponseState = SafetyResponseState.NONE,
    val timestamp: Long = 0L,
    /** Written by the in-app simulator, which raises and escalates its own alerts. */
    val simulated: Boolean = false,
) {
    /**
     * True when the MAX30102 pulse sensor detects skin/finger contact (`irValue >= 50000`).
     * Falls back to `heartRate > 0` for older firmware payloads that omit `hrContact`.
     */
    val hasHeartRateContact: Boolean
        get() = when (hrContact) {
            true -> true
            false -> false
            null -> (heartRate ?: 0) > 0
        }
}

data class VitalLogEntry(
    val timestamp: Long = 0L,
    val heartRate: Int? = null,
    val temperature: Double? = null,
)

data class Alert(
    val alertId: String = "",
    val workerId: String = "",
    val vestId: String = "",
    val siteId: String? = null,
    val siteName: String? = null,
    val floorNumber: String? = null,
    val type: AlertType = AlertType.VEST_OFFLINE,
    val severity: AlertSeverity = AlertSeverity.WARNING,
    val status: AlertStatus = AlertStatus.ACTIVE,
    val message: String = "",
    val createdAt: Long = 0L,
    val acknowledgedAt: Long? = null,
    /** The officer who said they're responding: uid, and their name at that moment. */
    val acknowledgedBy: String? = null,
    val acknowledgedByName: String? = null,
    /** When the engine flagged that no officer had responded in time, if it has. */
    val unansweredAt: Long? = null,
    val resolvedAt: Long? = null,
    val resolvedBy: String? = null,
    val incidentId: String? = null,
    val simulated: Boolean = false,
    /** Opened by the safety engine for a condition that can clear on its own (vest offline, a warning). */
    val autoResolve: Boolean = false,
    val resolutionNotes: String? = null,
)

data class Incident(
    val incidentId: String = "",
    val workerId: String = "",
    val vestId: String = "",
    val alertId: String? = null,
    val siteId: String? = null,
    val siteName: String? = null,
    val floorNumber: String? = null,
    val type: AlertType = AlertType.VEST_OFFLINE,
    val severity: AlertSeverity = AlertSeverity.DANGER,
    val heartRate: Int? = null,
    val temperature: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val createdAt: Long = 0L,
    val outcome: String? = null,
    val resolutionNotes: String? = null,
    val resolvedBy: String? = null,
)

data class ProjectSite(
    val projectId: String = "",
    val contractorId: String = "",
    val name: String = "",
    /** The site's address; the web saves it as both `address` and `location`. */
    val location: String = "",
    val active: Boolean = true,
    /** yyyy-MM-dd, or null when not set. */
    val startDate: String? = null,
    val durationMonths: Int? = null,
    val organizationId: String? = null,
)

/** A site's working day, opened by the start-of-shift check. One per site per date. */
data class Shift(
    val siteId: String = "",
    val date: String = "",
    val startedAt: Long? = null,
    val startedBy: String = "",
    val startedByName: String = "",
    /** The latest run of the check (the first run is the one that started the shift). */
    val checkedAt: Long? = null,
    val workerCount: Int = 0,
    val readyCount: Int = 0,
    val issues: List<String> = emptyList(),
)

data class VestAssignment(
    val assignmentId: String = "",
    val workerId: String = "",
    val vestId: String = "",
    val assignedAt: Long = 0L,
    val unassignedAt: Long? = null,
    val assignedBy: String = "",
)
