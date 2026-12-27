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
import com.huskydg.serverless.ui.onboarding.CloudflareTokenScreen
import com.huskydg.serverless.ui.onboarding.IntroScreen
import com.huskydg.serverless.ui.settings.SettingsScreen
import com.huskydg.serverless.ui.theme.ServerlessTheme

private object Routes {
    const val ONBOARD_INTRO = "onboard_intro"
    const val ONBOARD_CHAIN = "onboard_chain"
    const val ONBOARD_TOKEN = "onboard_token"
    const val HOME = "home"
    const val SETTINGS = "settings"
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
                    if (viewModel.onboardingDone.value) Routes.HOME else Routes.ONBOARD_INTRO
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
                        CloudflareTokenScreen(
                            viewModel = viewModel,
                            onDeployed = {
                                viewModel.finishOnboarding()
                                navController.navigate(Routes.HOME) { popUpTo(0) }
                            }
                        )
                    }
                    composable(Routes.HOME) {
                        HomeScreen(
                            viewModel = viewModel,
                            onOpenSettings = { navController.navigate(Routes.SETTINGS) }
                        )
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onLogout = { navController.navigate(Routes.ONBOARD_INTRO) { popUpTo(0) } }
                        )
                    }
                }
            }
        }
    }
}

private fun navigateReplacingStack(nav: NavHostController, route: String) {
    nav.navigate(route) { popUpTo(0) }
}
