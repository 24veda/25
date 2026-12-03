@file:OptIn(ExperimentalMaterial3Api::class)

package com.grammesh.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.grammesh.app.feature.chats.ChatScreen
import com.grammesh.app.feature.chats.ChatsScreen
import com.grammesh.app.feature.dashboard.DashboardScreen
import com.grammesh.app.feature.devices.NearbyScreen
import com.grammesh.app.feature.emergency.EmergencyScreen
import com.grammesh.app.feature.groups.GroupDetailScreen
import com.grammesh.app.feature.groups.GroupsScreen
import com.grammesh.app.feature.messages.MessageCentreScreen
import com.grammesh.app.feature.network.NetworkScreen
import com.grammesh.app.feature.onboarding.SetupScreen
import com.grammesh.app.feature.onboarding.WelcomeScreen
import com.grammesh.app.feature.settings.DiagnosticsScreen
import com.grammesh.app.feature.settings.SettingsScreen

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Filled.Home),
    Tab("nearby", "Nearby", Icons.Filled.Bluetooth),
    Tab("chats", "Chats", Icons.Filled.Forum),
    Tab("emergency", "Emergency", Icons.Filled.Warning),
    Tab("settings", "Settings", Icons.Filled.Settings)
)

@Composable
fun AppNav(vm: MeshViewModel) {
    val onboarded by vm.onboarded.collectAsStateWithLifecycle()
    if (onboarded == null) { Box(Modifier.fillMaxSize()); return }

    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route

    // After "Delete local data" the identity is gone: go back to the welcome screen.
    LaunchedEffect(onboarded) {
        if (onboarded == false && route != null && route != "welcome" && route != "setup") {
            nav.navigate("welcome") { popUpTo(0) }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (tabs.any { it.route == route }) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = route == t.route,
                        onClick = { nav.navigate(t.route) { popUpTo("home"); launchSingleTop = true } },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label) }
                    )
                }
            }
        }
    ) { pad ->
        NavHost(nav, startDestination = if (onboarded == true) "home" else "welcome", modifier = Modifier.padding(pad)) {
            composable("welcome") { WelcomeScreen(onContinue = { nav.navigate("setup") }) }
            composable("setup") { SetupScreen(vm, onDone = { nav.navigate("home") { popUpTo("welcome") { inclusive = true } } }) }
            composable("home") { DashboardScreen(vm, nav) }
            composable("nearby") { NearbyScreen(vm) }
            composable("chats") { ChatsScreen(vm, nav) }
            composable("emergency") { EmergencyScreen(vm) }
            composable("settings") { SettingsScreen(vm, nav) }
            composable("chat/{id}/{group}", listOf(navArgument("id") { type = NavType.StringType }, navArgument("group") { type = NavType.BoolType })) {
                ChatScreen(vm, it.arguments!!.getString("id")!!, it.arguments!!.getBoolean("group")) { nav.popBackStack() }
            }
            composable("groups") { GroupsScreen(vm, nav) { nav.popBackStack() } }
            composable("group/{gid}") { GroupDetailScreen(vm, it.arguments!!.getString("gid")!!) { nav.popBackStack() } }
            composable("messages") { MessageCentreScreen(vm) { nav.popBackStack() } }
            composable("network") { NetworkScreen(vm) { nav.popBackStack() } }
            composable("diagnostics") { DiagnosticsScreen(vm) { nav.popBackStack() } }
        }
    }
}
