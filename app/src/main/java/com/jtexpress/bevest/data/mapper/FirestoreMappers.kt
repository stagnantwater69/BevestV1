package com.jtexpress.bevest.data.mapper

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.jtexpress.bevest.domain.model.Alert
import com.jtexpress.bevest.domain.model.AlertSeverity
import com.jtexpress.bevest.domain.model.AlertStatus
import com.jtexpress.bevest.domain.model.AlertType
import com.jtexpress.bevest.domain.model.BillingCycle
import com.jtexpress.bevest.domain.model.Incident
import com.jtexpress.bevest.domain.model.ProjectSite
import com.jtexpress.bevest.domain.model.SafetyStatus
import com.jtexpress.bevest.domain.model.Shift
import com.jtexpress.bevest.domain.model.Subscription
import com.jtexpress.bevest.domain.model.SubscriptionPlans
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.domain.model.UserRole
import com.jtexpress.bevest.domain.model.Vest
import com.jtexpress.bevest.domain.model.VestAssignment
import com.jtexpress.bevest.domain.model.VestStatus
import com.jtexpress.bevest.domain.model.Worker
import com.jtexpress.bevest.domain.model.calculateAgeFromBirthdate
import com.jtexpress.bevest.utils.Validators

private fun DocumentSnapshot.str(key: String): String = getString(key).orEmpty()
private fun DocumentSnapshot.strOrNull(key: String): String? = getString(key)
private fun DocumentSnapshot.int(key: String): Int? = when (val v = get(key)) {
    is Number -> v.toInt()
    is String -> v.toIntOrNull()
    else -> null
}
private fun DocumentSnapshot.dbl(key: String): Double? = getDouble(key)
private fun DocumentSnapshot.bool(key: String, default: Boolean = false): Boolean = getBoolean(key) ?: default
private fun DocumentSnapshot.millis(key: String): Long? = when (val v = get(key)) {
    is Timestamp -> v.toDate().time
    is Long -> v
    is Double -> v.toLong()
    else -> null
}

fun DocumentSnapshot.toUser(): User = User(
    uid = id,
    firstName = str("firstName"),
    middleName = str("middleName"),
    lastName = str("lastName"),
    suffix = str("suffix"),
    email = str("email"),
    phone = Validators.formatPhoneWithCountryCode(str("phone")),
    role = UserRole.fromRaw(strOrNull("role")),
    contractorId = strOrNull("contractorId"),
    organizationId = strOrNull("organizationId")?.takeIf { it.isNotBlank() },
    siteId = strOrNull("siteId"),
    active = bool("active", true),
    subscription = (get("subscription") as? Map<*, *>)?.toSubscription(millis("createdAt")),
    mustChangePassword = bool("mustChangePassword", false),
)

private fun Any?.asMillis(): Long? = when (this) {
    is Timestamp -> toDate().time
    is java.util.Date -> time
    is Long -> this
    is Double -> toLong()
    else -> null
}

private fun Any?.asLong(): Long? = (this as? Number)?.toLong()

/**
 * Same fallbacks as getContractorSubscription() on the web: a missing or "NONE" plan
 * means no subscription, and any field the doc lacks comes from the plan's defaults.
 */
private fun Map<*, *>.toSubscription(createdAt: Long?): Subscription? {
    val planId = this["planId"] as? String
    if (planId.isNullOrBlank() || planId == "NONE") return null
    val isCustom = planId == SubscriptionPlans.CUSTOM_ID
    val plan = if (isCustom) null else SubscriptionPlans.fixedById(planId) ?: SubscriptionPlans.BUSINESS
    val cycle = BillingCycle.fromRaw(this["billingCycle"] as? String)
    val assigned = this["assignedAt"].asMillis() ?: createdAt
    return Subscription(
        planId = plan?.id ?: SubscriptionPlans.CUSTOM_ID,
        planName = plan?.name ?: "Custom",
        billingCycle = cycle,
        vestLimit = this["vestLimit"].asLong()?.toInt() ?: plan?.vests ?: 0,
        ssoLimit = this["ssoLimit"].asLong()?.toInt() ?: plan?.ssos ?: 0,
        storageGb = this["storageGb"].asLong()?.toInt() ?: plan?.storageGb ?: SubscriptionPlans.CUSTOM_STORAGE_GB,
        monthlyPrice = this["monthlyPrice"].asLong() ?: plan?.monthlyPrice ?: 0L,
        annualPrice = this["annualPrice"].asLong() ?: plan?.annualPrice ?: 0L,
        discountPercent = this["discountPercent"].asLong()?.toInt()
            ?: plan?.discountPercent ?: SubscriptionPlans.CUSTOM_DISCOUNT_PERCENT,
        assignedAt = assigned,
        renewDate = this["renewDate"].asMillis() ?: assigned?.let { SubscriptionPlans.renewalDate(it, cycle) },
        status = (this["status"] as? String)?.ifBlank { null } ?: "Active",
    )
}

fun DocumentSnapshot.toWorker(): Worker {
    val bday = strOrNull("birthday")
    val savedAge = int("age") ?: calculateAgeFromBirthdate(bday)
    return Worker(
        workerId = id,
        firstName = str("firstName"),
        middleName = str("middleName"),
        lastName = str("lastName"),
        phone = Validators.formatPhoneWithCountryCode(str("phone")),
        birthday = bday,
        age = savedAge,
        floorNumber = strOrNull("floorNumber")?.takeIf { it.isNotBlank() },
        jobPosition = strOrNull("jobPosition")?.takeIf { it.isNotBlank() },
        photoUrl = strOrNull("photoUrl"),
        contractorId = strOrNull("contractorId"),
        organizationId = strOrNull("organizationId")?.takeIf { it.isNotBlank() },
        siteId = strOrNull("siteId"),
        createdBy = strOrNull("createdBy")?.takeIf { it.isNotBlank() },
        assignedVestId = strOrNull("assignedVestId"),
        currentStatus = SafetyStatus.fromRaw(strOrNull("currentStatus")),
        active = bool("active", true),
    )
}

fun DocumentSnapshot.toVest(): Vest {
    val rawOnline = bool("online")
    val lastSeen = millis("lastSeen")
    // Freshness check: must have communicated within the last 12 seconds to be considered active online
    val diff = if (lastSeen != null) System.currentTimeMillis() - lastSeen else Long.MAX_VALUE
    val isRecentlySeen = lastSeen != null && (lastSeen > 100_000_000_000L) && diff <= 12_000L && diff >= -120_000L
    val isOnline = rawOnline && isRecentlySeen
    val rawStatus = VestStatus.fromRaw(strOrNull("status"))
    val assignedWorker = strOrNull("assignedWorkerId")?.takeIf { it.isNotBlank() }
    val inDir = bool("inCompanyDirectory")
    
    val effectiveStatus = when {
        rawStatus == VestStatus.MAINTENANCE -> VestStatus.MAINTENANCE
        isOnline && assignedWorker != null -> VestStatus.ACTIVE
        isOnline -> VestStatus.AVAILABLE
        assignedWorker != null -> VestStatus.ASSIGNED
        else -> VestStatus.OFFLINE
    }
    return Vest(
        vestId = id,
        assignedWorkerId = assignedWorker,
        status = effectiveStatus,
        batteryPercent = int("battery"),
        online = isOnline,
        lastSeen = lastSeen ?: 0L,
        inCompanyDirectory = inDir,
        companyId = strOrNull("companyId"),
        organizationId = strOrNull("organizationId")?.takeIf { it.isNotBlank() },
        siteId = strOrNull("siteId"),
        addedBySsoUid = strOrNull("addedBySsoUid")?.takeIf { it.isNotBlank() },
        macAddress = strOrNull("macAddress"),
        serialNumber = strOrNull("serialNumber") ?: strOrNull("esp32Serial"),
        wifiSsid = strOrNull("wifiSsid"),
        wifiRssi = int("wifiRssi") ?: int("rssi"),
    )
}

fun DocumentSnapshot.toAlert(): Alert = Alert(
    alertId = id,
    workerId = str("workerId"),
    vestId = str("vestId"),
    siteId = strOrNull("siteId")?.takeIf { it.isNotBlank() },
    siteName = strOrNull("siteName")?.takeIf { it.isNotBlank() },
    floorNumber = strOrNull("floorNumber")?.takeIf { it.isNotBlank() },
    type = AlertType.fromRaw(strOrNull("type")),
    severity = AlertSeverity.fromRaw(strOrNull("severity")),
    status = AlertStatus.fromRaw(strOrNull("status")),
    message = str("message"),
    createdAt = millis("createdAt") ?: 0L,
    acknowledgedAt = millis("acknowledgedAt"),
    acknowledgedBy = strOrNull("acknowledgedBy"),
    acknowledgedByName = strOrNull("acknowledgedByName"),
    unansweredAt = millis("unansweredAt"),
    resolvedAt = millis("resolvedAt"),
    resolvedBy = strOrNull("resolvedBy"),
    incidentId = strOrNull("incidentId"),
    simulated = getBoolean("simulated") == true,
    autoResolve = getBoolean("autoResolve") == true,
    resolutionNotes = strOrNull("resolutionNotes"),
)

fun DocumentSnapshot.toShift(): Shift = Shift(
    siteId = str("siteId"),
    date = str("date"),
    startedAt = millis("startedAt"),
    startedBy = str("startedBy"),
    startedByName = str("startedByName"),
    checkedAt = millis("checkedAt"),
    workerCount = int("workerCount") ?: 0,
    readyCount = int("readyCount") ?: 0,
    issues = (get("issues") as? List<*>)?.filterIsInstance<String>().orEmpty(),
)

fun DocumentSnapshot.toIncident(): Incident {
    val rawNotes = strOrNull("resolutionNotes")?.takeIf { it.isNotBlank() }
    val rawOutcome = strOrNull("outcome")?.takeIf { it.isNotBlank() }
    val isResolvedStatus = strOrNull("status")?.equals("RESOLVED", ignoreCase = true) == true || millis("resolvedAt") != null
    val effectiveNotes = rawNotes ?: rawOutcome ?: if (isResolvedStatus) "Resolved" else null
    val effectiveOutcome = rawOutcome ?: rawNotes ?: if (isResolvedStatus) "Resolved" else null

    return Incident(
        incidentId = id,
        workerId = str("workerId"),
        vestId = str("vestId"),
        alertId = strOrNull("alertId"),
        siteId = strOrNull("siteId")?.takeIf { it.isNotBlank() },
        siteName = strOrNull("siteName")?.takeIf { it.isNotBlank() },
        floorNumber = strOrNull("floorNumber")?.takeIf { it.isNotBlank() },
        type = AlertType.fromRaw(strOrNull("type")),
        severity = AlertSeverity.fromRaw(strOrNull("severity")),
        heartRate = int("heartRate"),
        temperature = dbl("temperature"),
        latitude = dbl("latitude"),
        longitude = dbl("longitude"),
        createdAt = millis("createdAt") ?: 0L,
        outcome = effectiveOutcome,
        resolutionNotes = effectiveNotes,
        resolvedBy = strOrNull("resolvedBy"),
    )
}

fun DocumentSnapshot.toProjectSite(): ProjectSite = ProjectSite(
    projectId = id,
    contractorId = str("contractorId"),
    name = str("name").ifBlank { id },
    location = strOrNull("address")?.takeIf { it.isNotBlank() } ?: str("location"),
    active = bool("active", true),
    startDate = strOrNull("startDate")?.takeIf { it.isNotBlank() },
    durationMonths = int("durationMonths"),
    organizationId = strOrNull("organizationId")?.takeIf { it.isNotBlank() },
)

fun DocumentSnapshot.toVestAssignment(): VestAssignment = VestAssignment(
    assignmentId = id,
    workerId = str("workerId"),
    vestId = str("vestId"),
    assignedAt = millis("assignedAt") ?: 0L,
    unassignedAt = millis("unassignedAt"),
    assignedBy = str("assignedBy"),
)
