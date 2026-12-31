package com.pgkchamps.parentalcontrol

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.pgkchamps.parentalcontrol.data.firebase.FirebaseRepository
import com.pgkchamps.parentalcontrol.data.model.DeviceRole
import com.pgkchamps.parentalcontrol.data.security.LocalStorage
import com.pgkchamps.parentalcontrol.ui.screens.ChildSetupScreen
import com.pgkchamps.parentalcontrol.ui.screens.ChildStatusScreen
import com.pgkchamps.parentalcontrol.ui.screens.ParentDashboardScreen
import com.pgkchamps.parentalcontrol.ui.screens.ParentSetupScreen
import com.pgkchamps.parentalcontrol.ui.screens.RoleSelectionScreen
import com.pgkchamps.parentalcontrol.ui.theme.ParentalControlTheme
import com.pgkchamps.parentalcontrol.ui.theme.ThemePreferences
import com.pgkchamps.parentalcontrol.ui.viewmodel.ParentViewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val localStorage = LocalStorage(this)
        val repository = FirebaseRepository(localStorage)

        setContent {
            var isDarkTheme by remember { mutableStateOf(ThemePreferences.isDarkTheme(this)) }

            val notifLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        this@MainActivity,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            ParentalControlTheme(darkTheme = isDarkTheme) {
                val navController = rememberNavController()
                val startRoute = remember {
                    when (localStorage.getRole()) {
                        DeviceRole.PARENT -> if (localStorage.getFamilyId() != null) ROUTE_PARENT_DASHBOARD else ROUTE_ROLE_SELECT
                        DeviceRole.CHILD -> if (localStorage.getFamilyId() != null) ROUTE_CHILD_STATUS else ROUTE_ROLE_SELECT
                        DeviceRole.NONE -> ROUTE_ROLE_SELECT
                    }
                }

                NavHost(navController = navController, startDestination = startRoute) {
                    composable(ROUTE_ROLE_SELECT) {
                        RoleSelectionScreen(
                            isDarkTheme = isDarkTheme,
                            onToggleTheme = {
                                isDarkTheme = !isDarkTheme
                                ThemePreferences.setDarkTheme(this@MainActivity, isDarkTheme)
                            },
                            onSelectParent = { navController.navigate(ROUTE_PARENT_SETUP) },
                            onSelectChild = { navController.navigate(ROUTE_CHILD_SETUP) }
                        )
                    }

                    composable(ROUTE_PARENT_SETUP) {
                        ParentSetupScreen(
                            repository = repository,
                            onBack = { navController.popBackStack() },
                            onSetupCompleted = {
                                navController.navigate(ROUTE_PARENT_DASHBOARD) {
                                    popUpTo(ROUTE_ROLE_SELECT) { inclusive = true }
                                }
                            }
                        )
                    }

                    composable(ROUTE_CHILD_SETUP) {
                        ChildSetupScreen(
                            repository = repository,
                            onBack = { navController.popBackStack() },
                            onPaired = {
                                navController.navigate(ROUTE_CHILD_STATUS) {
                                    popUpTo(ROUTE_ROLE_SELECT) { inclusive = true }
                                }
                            }
                        )
                    }

                    composable(ROUTE_PARENT_DASHBOARD) {
                        val parentViewModel: ParentViewModel = viewModel()
                        ParentDashboardScreen(
                            viewModel = parentViewModel,
                            isDarkTheme = isDarkTheme,
                            onToggleTheme = { nextDark ->
                                isDarkTheme = nextDark
                                ThemePreferences.setDarkTheme(this@MainActivity, nextDark)
                            },
                            onExitSession = {
                                navController.navigate(ROUTE_ROLE_SELECT) {
                                    popUpTo(0) { inclusive = true }
                                }
                            }
                        )
                    }

                    composable(ROUTE_CHILD_STATUS) {
                        ChildStatusScreen()
                    }
                }
            }
        }
    }

    companion object {
        private const val ROUTE_ROLE_SELECT = "role_select"
        private const val ROUTE_PARENT_SETUP = "parent_setup"
        private const val ROUTE_CHILD_SETUP = "child_setup"
        private const val ROUTE_PARENT_DASHBOARD = "parent_dashboard"
        private const val ROUTE_CHILD_STATUS = "child_status"
    }
}