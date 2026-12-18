package com.jtexpress.bevest.ui.contractor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.jtexpress.bevest.notifications.DeepLink
import kotlinx.coroutines.flow.Flow
import com.jtexpress.bevest.BuildConfig
import com.jtexpress.bevest.domain.model.User
import com.jtexpress.bevest.navigation.Routes
import com.jtexpress.bevest.ui.common.BottomTab
import com.jtexpress.bevest.ui.theme.BevestIcons
import com.jtexpress.bevest.ui.common.RoleScaffold
import com.jtexpress.bevest.ui.common.profileDestinations

/**
 * Jump to another bottom tab the way the bar itself does, routing straight to the
 * original root tab destination without restoring nested child stacks.
 */
private fun NavHostController.openTab(route: String) {
    val popped = popBackStack(route, inclusive = false)
    if (!popped) {
        navigate(route) {
            popUpTo(Routes.CONTRACTOR_DASHBOARD) { saveState = false }
            launchSingleTop = true
            restoreState = false
        }
    }
}

@Composable
fun ContractorArea(
    user: User,
    onSignOut: () -> Unit,
    deepLinks: Flow<DeepLink>? = null,
) {
    val contractorId = user.contractorId ?: user.uid
    val navController = rememberNavController()

    // Danger on any site: a normal notification. The siren is for SSOs only.
    val alertWatcher: ContractorAlertWatcherHost = hiltViewModel()
    DisposableEffect(contractorId) {
        alertWatcher.start(contractorId)
        onDispose { alertWatcher.stop() }
    }

    LaunchedEffect(deepLinks) {
        deepLinks?.collect { link ->
            when (link.type) {
                "INCIDENT" -> navController.navigate(Routes.withArg(Routes.SSO_INCIDENT_DETAIL, link.targetId))
                // Contractors don't handle alerts themselves; show where incidents land.
                "ALERT" -> navController.navigate(Routes.CONTRACTOR_INCIDENTS)
            }
        }
    }

    RoleScaffold(
        navController = navController,
        tabs = buildList {
            add(BottomTab(Routes.CONTRACTOR_DASHBOARD, "Dashboard", BevestIcons.Dashboard))
            add(BottomTab(Routes.CONTRACTOR_SITES, "Sites", BevestIcons.Location))
            add(BottomTab(Routes.CONTRACTOR_SSOS, "SSO", BevestIcons.Officer))
            add(BottomTab(Routes.CONTRACTOR_REPORTS, "Reports", BevestIcons.Reports))
            add(BottomTab(Routes.CONTRACTOR_SUBSCRIPTION, "Plan", BevestIcons.Subscription))
        },
        startRoute = Routes.CONTRACTOR_DASHBOARD,
    ) { navController ->
        composable(Routes.CONTRACTOR_DASHBOARD) {
            ContractorDashboardScreen(
                user = user,
                onOpenProfile = { navController.navigate(Routes.PROFILE) },
                onOpenSsos = { navController.openTab(Routes.CONTRACTOR_SSOS) },
                onOpenReport = { key -> navController.navigate(Routes.withArg(Routes.CONTRACTOR_REPORT_DETAIL, key)) },
                onOpenIncidents = { navController.navigate(Routes.CONTRACTOR_INCIDENTS) },
                onOpenSubscription = { navController.openTab(Routes.CONTRACTOR_SUBSCRIPTION) },
            )
        }
        composable(Routes.CONTRACTOR_SITES) {
            ContractorSitesScreen(
                user = user,
                onAdd = { navController.navigate(Routes.withArg(Routes.CONTRACTOR_SITE_FORM, SiteFormViewModel.NEW)) },
                onEdit = { id ->
                    navController.navigate(Routes.withArg(Routes.CONTRACTOR_SITE_FORM, android.net.Uri.encode(id)))
                },
            )
        }
        composable("${Routes.CONTRACTOR_SITE_FORM}/{siteId}") {
            SiteFormScreen(user = user, onDone = { navController.popBackStack() })
        }
        composable(Routes.CONTRACTOR_SUBSCRIPTION) {
            ContractorSubscriptionScreen(
                user = user,
                onOpenProfile = { navController.navigate(Routes.PROFILE) },
            )
        }
        composable(Routes.CONTRACTOR_SSOS) {
            ContractorSsosScreen(
                user = user,
                onAdd = { navController.navigate(Routes.CONTRACTOR_ADD_SSO) },
                onOpen = { uid -> navController.navigate(Routes.withArg(Routes.CONTRACTOR_SSO_DETAIL, uid)) },
            )
        }
        composable("${Routes.CONTRACTOR_SSO_DETAIL}/{uid}") { entry ->
            SsoProfileScreen(
                contractorId = contractorId,
                uid = entry.arguments?.getString("uid").orEmpty(),
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.CONTRACTOR_ADD_SSO) {
            AddSsoScreen(contractor = user, onDone = { navController.popBackStack() })
        }
        composable(Routes.CONTRACTOR_REPORTS) {
            ContractorReportsScreen(
                user = user,
                onOpenReport = { key -> navController.navigate(Routes.withArg(Routes.CONTRACTOR_REPORT_DETAIL, key)) },
                onOpenIncidents = { navController.navigate(Routes.CONTRACTOR_INCIDENTS) },
                onOpenSsos = { navController.openTab(Routes.CONTRACTOR_SSOS) },
            )
        }
        composable("${Routes.CONTRACTOR_REPORT_DETAIL}/{monthKey}") { entry ->
            MonthlyReportDetailScreen(
                contractorId = contractorId,
                monthKey = entry.arguments?.getString("monthKey").orEmpty(),
                onBack = { navController.popBackStack() },
            )
        }
        composable(Routes.CONTRACTOR_INCIDENTS) {
            ContractorIncidentsScreen(
                contractorId = contractorId,
                onOpenIncident = { id -> navController.navigate(Routes.withArg(Routes.SSO_INCIDENT_DETAIL, id)) },
                onBack = { navController.popBackStack() },
            )
        }
        composable("${Routes.SSO_INCIDENT_DETAIL}/{incidentId}") { entry ->
            com.jtexpress.bevest.ui.sso.IncidentDetailScreen(
                incidentId = entry.arguments?.getString("incidentId").orEmpty(),
                actorId = user.uid,
                onBack = { navController.popBackStack() },
            )
        }
        profileDestinations(navController, onSignOut)
    }
}
