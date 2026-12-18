package com.soniclog.acoustics.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.soniclog.acoustics.R
import com.soniclog.acoustics.SonicLogContainer
import com.soniclog.acoustics.data.prefs.SonicLogSettings
import com.soniclog.acoustics.ui.screens.EvidenceSnoreScreen
import com.soniclog.acoustics.ui.screens.MeterDoseScreen
import com.soniclog.acoustics.ui.screens.RoomGenScreen
import com.soniclog.acoustics.ui.screens.SettingsScreen
import com.soniclog.acoustics.ui.screens.SpectrumScreen
import com.soniclog.acoustics.ui.theme.SonicColors

private enum class SonicTab(
    val route: String,
    @StringRes val labelRes: Int,
    val icon: ImageVector
) {
    METER("meter", R.string.nav_meter, Icons.Filled.Speed),
    SPECTRUM("spectrum", R.string.nav_spectrum, Icons.Filled.Equalizer),
    ROOM("room", R.string.nav_room, Icons.Filled.MeetingRoom),
    EVIDENCE("evidence", R.string.nav_evidence, Icons.Filled.VerifiedUser),
    SETTINGS("settings", R.string.nav_settings, Icons.Filled.Tune)
}

@Composable
fun SonicLogRoot(
    container: SonicLogContainer,
    settings: SonicLogSettings
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: SonicTab.METER.route

    Scaffold(
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                SonicTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.labelRes), fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = SonicColors.HotPink,
                            selectedTextColor = SonicColors.PinkBright,
                            indicatorColor = SonicColors.HotPink.copy(alpha = 0.16f)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = SonicTab.METER.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(SonicTab.METER.route) {
                MeterDoseScreen(container = container, settings = settings)
            }
            composable(SonicTab.SPECTRUM.route) {
                SpectrumScreen(container = container, settings = settings)
            }
            composable(SonicTab.ROOM.route) {
                RoomGenScreen(container = container)
            }
            composable(SonicTab.EVIDENCE.route) {
                EvidenceSnoreScreen(container = container)
            }
            composable(SonicTab.SETTINGS.route) {
                SettingsScreen(container = container, settings = settings)
            }
        }
    }
}
