package com.huskydg.serverless

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.remember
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

private object Routes {
    const val ONBOARD_INTRO = "onboard_intro"
    const val ONBOARD_CHAIN = "onboard_chain"
    const val ONBOARD_TOKEN = "onboard_token"
    const val HOME = "home"
    const val SETTINGS = "settings"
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

                NavHost(
                    navController = navController,
                    startDestination = startRoute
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
                        HomeScreen(
                            viewModel = viewModel,
                            onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                            onAddWorker = { navController.navigate(Routes.ADD_WORKER) },
                            onAddSub = { navController.navigate(Routes.ADD_SUB) }
                        )
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    listOf(Routes.ADD_WORKER to false, Routes.ADD_SUB to true).forEach { (route, isSub) ->
                        composable(route) {
                            AddWorkerScreen(
                                viewModel = viewModel,
                                isSub = isSub,
                                onDone = { navController.popBackStack(Routes.HOME, inclusive = false) },
                                onBack = { navController.popBackStack(Routes.HOME, inclusive = false) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun navigateReplacingStack(nav: NavHostController, route: String) {
    nav.navigate(route) { popUpTo(0) }
}
