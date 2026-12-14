package com.jtexpress.bevest.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Bloodtype
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.Engineering
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.SettingsSuggest
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SignalWifiOff
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.jtexpress.bevest.domain.model.AlertType
import com.jtexpress.bevest.domain.model.MotionState
import com.jtexpress.bevest.domain.model.SafetyStatus
import com.jtexpress.bevest.domain.model.VestStatus

/**
 * One icon per concept, used everywhere that concept appears. Safety status is never
 * communicated by color alone (plan section 23) — these icons carry the same meaning.
 */
object BevestIcons {

    // Navigation
    val Dashboard: ImageVector = Icons.Outlined.Dashboard
    val Workers: ImageVector = Icons.Outlined.Groups
    val Map: ImageVector = Icons.Outlined.Map
    val Alerts: ImageVector = Icons.Outlined.NotificationsActive
    val Vests: ImageVector = Icons.Outlined.Shield
    val Profile: ImageVector = Icons.Outlined.AccountCircle
    val Contractors: ImageVector = Icons.Outlined.Business
    val System: ImageVector = Icons.Outlined.SettingsSuggest
    val Reports: ImageVector = Icons.Outlined.Assessment
    val Subscription: ImageVector = Icons.Outlined.CreditCard

    // Sensors
    val HeartRate: ImageVector = Icons.Outlined.Favorite
    val Temperature: ImageVector = Icons.Outlined.DeviceThermostat
    val Motion: ImageVector = Icons.AutoMirrored.Outlined.DirectionsRun
    val Location: ImageVector = Icons.Outlined.LocationOn
    val Battery: ImageVector = Icons.Outlined.BatteryFull
    val BatteryLow: ImageVector = Icons.Outlined.BatteryAlert
    val Signal: ImageVector = Icons.Outlined.Sensors
    val NoSignal: ImageVector = Icons.Outlined.SignalWifiOff

    // Actions
    val Add: ImageVector = Icons.Outlined.Add
    val Scan: ImageVector = Icons.Outlined.QrCodeScanner
    val Refresh: ImageVector = Icons.Outlined.Refresh
    val Build: ImageVector = Icons.Outlined.Build
    val Maintenance: ImageVector = Icons.Outlined.Build
    val Simulator: ImageVector = Icons.Outlined.Build
    val History: ImageVector = Icons.Outlined.History
    val Timer: ImageVector = Icons.Outlined.Timer
    val LastSeen: ImageVector = Icons.Outlined.AccessTime
    val WorkerId: ImageVector = Icons.Outlined.Badge
    val Officer: ImageVector = Icons.Outlined.Engineering

    // Empty / error states
    val EmptyInbox: ImageVector = Icons.Outlined.Inbox
    val NoResults: ImageVector = Icons.Outlined.SearchOff
    val NoWorkers: ImageVector = Icons.Outlined.PersonSearch
    val Offline: ImageVector = Icons.Outlined.CloudOff
    val Error: ImageVector = Icons.Outlined.ErrorOutline

    /** Single worker wearing a construction hard hat. */
    val SingleWorkerHardHat: ImageVector by lazy {
        ImageVector.Builder(
            name = "SingleWorkerHardHat",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val stroke = SolidColor(Color.Black)
            // Hard hat dome
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(7.5f, 8.5f)
                curveTo(7.5f, 5.5f, 9.5f, 3.5f, 12f, 3.5f)
                curveTo(14.5f, 3.5f, 16.5f, 5.5f, 16.5f, 8.5f)
            }
            // Hard hat center rib & brim
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3.2f)
                lineTo(12f, 6.2f)
                moveTo(6.0f, 8.5f)
                lineTo(18.0f, 8.5f)
            }
            // Face / head under brim
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.3f, 8.5f)
                verticalLineTo(9.8f)
                curveTo(8.3f, 12.0f, 9.9f, 13.6f, 12f, 13.6f)
                curveTo(14.1f, 13.6f, 15.7f, 12.0f, 15.7f, 9.8f)
                verticalLineTo(8.5f)
            }
            // Shoulders
            path(
                stroke = stroke,
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4.5f, 20.5f)
                curveTo(4.5f, 17.5f, 7.3f, 15.8f, 12f, 15.8f)
                curveTo(16.7f, 15.8f, 19.5f, 17.5f, 19.5f, 20.5f)
            }
        }.build()
    }

    /** Group of workers wearing construction hard hats. */
    val GroupWorkersHardHat: ImageVector by lazy {
        ImageVector.Builder(
            name = "GroupWorkersHardHat",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val stroke = SolidColor(Color.Black)
            // Center worker hard hat dome, rib, brim
            path(
                stroke = stroke,
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.8f, 7.8f)
                curveTo(8.8f, 5.5f, 10.2f, 4.0f, 12f, 4.0f)
                curveTo(13.8f, 4.0f, 15.2f, 5.5f, 15.2f, 7.8f)
                moveTo(12f, 3.8f)
                lineTo(12f, 6.0f)
                moveTo(7.8f, 7.8f)
                lineTo(16.2f, 7.8f)
            }
            // Center worker face & shoulders
            path(
                stroke = stroke,
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(9.4f, 7.8f)
                verticalLineTo(9.0f)
                curveTo(9.4f, 10.8f, 10.5f, 12.1f, 12f, 12.1f)
                curveTo(13.5f, 12.1f, 14.6f, 10.8f, 14.6f, 9.0f)
                verticalLineTo(7.8f)
                moveTo(6.4f, 20.2f)
                curveTo(6.4f, 17.3f, 8.6f, 15.2f, 12f, 15.2f)
                curveTo(15.4f, 15.2f, 17.6f, 17.3f, 17.6f, 20.2f)
            }
            // Left worker hard hat, face & shoulder
            path(
                stroke = stroke,
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(2.7f, 9.8f)
                curveTo(2.7f, 8.0f, 3.7f, 7.0f, 5.0f, 7.0f)
                curveTo(6.3f, 7.0f, 7.3f, 8.0f, 7.3f, 9.8f)
                moveTo(2.0f, 9.8f)
                lineTo(7.8f, 9.8f)
                moveTo(3.3f, 9.8f)
                verticalLineTo(10.6f)
                curveTo(3.3f, 11.9f, 4.0f, 12.8f, 5.0f, 12.8f)
                curveTo(6.0f, 12.8f, 6.7f, 11.9f, 6.7f, 10.6f)
                verticalLineTo(9.8f)
                moveTo(1.6f, 19.2f)
                curveTo(1.6f, 16.9f, 3.1f, 15.4f, 5.4f, 15.4f)
                curveTo(6.0f, 15.4f, 6.6f, 15.5f, 7.1f, 15.7f)
            }
            // Right worker hard hat, face & shoulder
            path(
                stroke = stroke,
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(16.7f, 9.8f)
                curveTo(16.7f, 8.0f, 17.7f, 7.0f, 19.0f, 7.0f)
                curveTo(20.3f, 7.0f, 21.3f, 8.0f, 21.3f, 9.8f)
                moveTo(16.2f, 9.8f)
                lineTo(22.0f, 9.8f)
                moveTo(17.3f, 9.8f)
                verticalLineTo(10.6f)
                curveTo(17.3f, 11.9f, 18.0f, 12.8f, 19.0f, 12.8f)
                curveTo(20.0f, 12.8f, 20.7f, 11.9f, 20.7f, 10.6f)
                verticalLineTo(9.8f)
                moveTo(22.4f, 19.2f)
                curveTo(22.4f, 16.9f, 20.9f, 15.4f, 18.6f, 15.4f)
                curveTo(18.0f, 15.4f, 17.4f, 15.5f, 16.9f, 15.7f)
            }
        }.build()
    }

    fun forStatus(status: SafetyStatus): ImageVector = when (status) {
        SafetyStatus.NORMAL -> Icons.Outlined.CheckCircle
        SafetyStatus.WARNING -> Icons.Outlined.WarningAmber
        SafetyStatus.DANGER -> Icons.Filled.Warning
        SafetyStatus.EMERGENCY -> Icons.Filled.Warning
        SafetyStatus.OFFLINE -> Icons.Outlined.CloudOff
    }

    fun forMotion(state: MotionState): ImageVector = when (state) {
        MotionState.MOVING -> Icons.AutoMirrored.Outlined.DirectionsRun
        MotionState.FALL_DETECTED -> Icons.Filled.Warning
        MotionState.INACTIVE -> Icons.Outlined.Timer
        else -> Icons.Outlined.Sensors
    }

    fun forVestStatus(status: VestStatus): ImageVector = when (status) {
        VestStatus.ACTIVE, VestStatus.ASSIGNED -> Icons.Outlined.CheckCircle
        VestStatus.AVAILABLE -> Icons.Outlined.Shield
        VestStatus.MAINTENANCE -> Icons.Outlined.Build
        VestStatus.OFFLINE -> Icons.Outlined.CloudOff
    }

    fun forAlertType(type: AlertType): ImageVector = when (type) {
        AlertType.HEART_RATE_WARNING -> Icons.Outlined.Favorite
        AlertType.TEMPERATURE_WARNING -> Icons.Outlined.DeviceThermostat
        AlertType.FALL_DETECTED -> Icons.Filled.Warning
        AlertType.INACTIVITY -> Icons.Outlined.Timer
        AlertType.EMERGENCY_REQUEST -> Icons.Outlined.NotificationsActive
        AlertType.NO_SAFETY_RESPONSE -> Icons.Outlined.Bloodtype
        AlertType.VEST_OFFLINE -> Icons.Outlined.CloudOff
        AlertType.LOW_BATTERY -> Icons.Outlined.BatteryAlert
    }
}
