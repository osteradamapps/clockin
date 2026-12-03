package com.osteradamapps.clockin.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.osteradamapps.clockin.AppContainer
import com.osteradamapps.clockin.R
import com.osteradamapps.clockin.ShaotApp
import com.osteradamapps.clockin.data.AccountState
import com.osteradamapps.clockin.ui.clock.ClockScreen
import com.osteradamapps.clockin.ui.onboarding.OnboardingScreen
import com.osteradamapps.clockin.ui.schedule.ScheduleScreen
import com.osteradamapps.clockin.ui.settings.SettingsScreen

@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as ShaotApp).container

private enum class Tab(val route: String, val label: Int, val icon: ImageVector) {
    CLOCK("clock", R.string.tab_clock, Icons.Outlined.Schedule),
    SCHEDULE("schedule", R.string.tab_schedule, Icons.Outlined.EventRepeat),
    SETTINGS("settings", R.string.tab_settings, Icons.Outlined.Settings),
}

@Composable
fun AppRoot() {
    val container = appContainer()
    val account by container.store.account.collectAsState(initial = null)
    when (val a = account) {
        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> if (!a.onboarded || !a.hasSheet) OnboardingScreen() else MainTabs(a)
    }
}

@Composable
private fun MainTabs(account: AccountState) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route ?: Tab.CLOCK.route
    val tabs = remember { Tab.entries }
    Scaffold(
        bottomBar = {
            NavigationBar(Modifier.testTag("bottom_nav")) {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = current == tab.route,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.label)) },
                        modifier = Modifier.testTag("tab_${tab.route}"),
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.CLOCK.route, modifier = Modifier.padding(padding).consumeWindowInsets(padding)) {
            composable(Tab.CLOCK.route) { ClockScreen(account) }
            composable(Tab.SCHEDULE.route) { ScheduleScreen() }
            composable(Tab.SETTINGS.route) { SettingsScreen(account) }
        }
    }
}
