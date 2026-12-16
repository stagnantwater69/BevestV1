package com.jtexpress.bevest.ui.sso

import android.content.Context
import androidx.lifecycle.ViewModel
import com.jtexpress.bevest.domain.model.Alert
import com.jtexpress.bevest.domain.safety.FallPopupState
import com.jtexpress.bevest.domain.safety.SafetyWatcher
import com.jtexpress.bevest.notifications.MonitoringService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * Starts site monitoring for the signed-in SSO. Monitoring deliberately outlives this
 * screen — [MonitoringService] keeps it running in the background — and only signing
 * out stops it ([com.jtexpress.bevest.navigation.SessionManager]).
 */
@HiltViewModel
class SafetyWatcherHost @Inject constructor(
    private val watcher: SafetyWatcher,
) : ViewModel() {
    val fallPopup: StateFlow<FallPopupState?> = watcher.fallPopup

    fun start(context: Context, ssoUid: String?, siteId: String?) {
        // Directly too, in case the service can't start on this device right now.
        watcher.start(ssoUid, siteId)
        if (!siteId.isNullOrBlank()) MonitoringService.start(context.applicationContext, siteId)
    }
    fun stop() = watcher.stop()
    fun dismissFallPopup(alert: Alert) = watcher.dismissFallPopup(alert)
    fun acknowledgeFall(alert: Alert, byUserId: String) = watcher.acknowledgeFall(alert, byUserId)
    fun resolveFall(alert: Alert, byUserId: String) = watcher.resolveFall(alert, byUserId)

}
