package com.huskydg.serverless

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.huskydg.serverless.ui.home.HomeScreen
import com.huskydg.serverless.ui.onboarding.ChainExplainScreen
import com.huskydg.serverless.ui.onboarding.AddWorkerScreen
import com.huskydg.serverless.ui.onboarding.IntroScreen
import com.huskydg.serverless.ui.settings.SettingsScreen
import com.huskydg.serverless.ui.theme.ServerlessTheme
import com.huskydg.serverless.ui.workers.WorkersScreen

private object Routes {
    const val ONBOARD_INTRO = "onboard_intro"
    const val ONBOARD_CHAIN = "onboard_chain"
    const val ONBOARD_TOKEN = "onboard_token"
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val WORKERS = "workers"
    const val ADD_WORKER = "add_worker"
    const val ADD_SUB = "add_sub"
}

class MainActivity : ComponentActivity() {

    private val viewModel: ServerlessViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ServerlessTheme {
                // Read once: changing startDestination later would rebuild the graph under us.
                val startRoute = remember {
                    // A Worker already on the dashboard must stay reachable, even if it never answered.
                    if (viewModel.onboardingDone.value || viewModel.data.value.workers.isNotEmpty()) Routes.HOME
                    else Routes.ONBOARD_INTRO
                }
                val navController = rememberNavController()

                val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route

                Scaffold(bottomBar = { BottomBar(navController, currentRoute) }) { padding ->
                NavHost(
                    navController = navController,
                    startDestination = startRoute,
                    // Each screen handles the top inset itself; this only keeps clear of the bar.
                    modifier = Modifier.padding(bottom = padding.calculateBottomPadding())
                        .consumeWindowInsets(PaddingValues(bottom = padding.calculateBottomPadding()))
                ) {
                    composable(Routes.ONBOARD_INTRO) {
                        IntroScreen(onNext = { navController.navigate(Routes.ONBOARD_CHAIN) })
                    }
                    composable(Routes.ONBOARD_CHAIN) {
                        ChainExplainScreen(onNext = { navController.navigate(Routes.ONBOARD_TOKEN) })
                    }
                    composable(Routes.ONBOARD_TOKEN) {
                        AddWorkerScreen(
                            viewModel = viewModel,
                            isSub = false,
                            onDone = {
                                viewModel.finishOnboarding()
                                navController.navigate(Routes.HOME) { popUpTo(0) }
                            },
                            onBack = null
                        )
                    }
                    composable(Routes.HOME) {
                        HomeScreen(viewModel = viewModel, onOpenWorkers = { navController.openTab(Routes.WORKERS) })
                    }
                    composable(Routes.WORKERS) {
                        WorkersScreen(
                            viewModel = viewModel,
                            onAddWorker = { navController.navigate(Routes.ADD_WORKER) },
                            onAddSub = { navController.navigate(Routes.ADD_SUB) }
                        )
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(viewModel = viewModel)
                    }
                    listOf(Routes.ADD_WORKER to false, Routes.ADD_SUB to true).forEach { (route, isSub) ->
                        composable(route) {
                            AddWorkerScreen(
                                viewModel = viewModel,
                                isSub = isSub,
                                onDone = { navController.popBackStack(route, inclusive = true) },
                                onBack = { navController.popBackStack(route, inclusive = true) }
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

/** Shown on the three main screens only, not during onboarding or while adding a Worker. */
@Composable
private fun BottomBar(navController: NavHostController, currentRoute: String?) {
    val tabs = listOf(
        Triple(Routes.HOME, R.string.nav_home, Icons.Filled.Home),
        Triple(Routes.WORKERS, R.string.nav_workers, Icons.Filled.Dns),
        Triple(Routes.SETTINGS, R.string.settings, Icons.Filled.Settings)
    )
    if (tabs.none { it.first == currentRoute }) return
    NavigationBar {
        tabs.forEach { (route, label, icon) ->
            NavigationBarItem(
                selected = route == currentRoute,
                onClick = { navController.openTab(route) },
                icon = { Icon(icon, null) },
                label = { Text(stringResource(label)) }
            )
        }
    }
}

/** Switches tabs without piling them up; Back from any tab returns to Home. */
private fun NavHostController.openTab(route: String) {
    navigate(route) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
