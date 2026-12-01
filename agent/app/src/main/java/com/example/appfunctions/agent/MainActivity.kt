/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.example.appfunctions.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.util.Consumer
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navDeepLink
import com.example.appfunctions.agent.domain.tools.ToolRef
import com.example.appfunctions.agent.ui.screens.agentdemo.AgentDemoScreen
import com.example.appfunctions.agent.ui.screens.agentdemo.ConnectedAppsScreen
import com.example.appfunctions.agent.ui.screens.agentdemo.SettingsScreen
import com.example.appfunctions.agent.ui.screens.debugging.DebuggingScreen
import com.example.appfunctions.agent.ui.screens.debugging.DebuggingViewModel
import com.example.appfunctions.agent.ui.screens.diagnostics.DiagnosticsRunScreen
import com.example.appfunctions.agent.ui.screens.diagnostics.DiagnosticsRunViewModel
import com.example.appfunctions.agent.ui.screens.diagnostics.DiagnosticsScreen
import com.example.appfunctions.agent.ui.screens.main.AppStatus
import com.example.appfunctions.agent.ui.screens.main.MainViewModel
import com.example.appfunctions.agent.ui.screens.main.StatusWarningDialog
import com.example.appfunctions.agent.ui.screens.providers.ProviderEditorScreen
import com.example.appfunctions.agent.ui.screens.providers.ProviderEditorViewModel
import com.example.appfunctions.agent.ui.screens.tools.DataSharingPolicyScreen
import com.example.appfunctions.agent.ui.screens.tools.FunctionDetailScreen
import com.example.appfunctions.agent.ui.screens.tools.FunctionDetailViewModel
import com.example.appfunctions.agent.ui.screens.tools.ToolExposureScreen
import com.example.appfunctions.agent.ui.theme.AppFunctionsAgentTheme
import dagger.hilt.android.AndroidEntryPoint

/**
 * The main activity of the application.
 *
 * This activity sets up the navigation host and bottom bar, and checks for required permissions on
 * startup.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.IS_RETAIL) {
            // Only requesting location permission onStart when running for demo purpose
            requestPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
        enableEdgeToEdge()
        setContent {
            AppFunctionsAgentTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    MainScreen(onCloseApp = { finish() })
                }
            }
        }
    }

    companion object {
        internal const val DEEPLINK_SCHEME = "appfunctions-agent"
        internal const val DEEPLINK_HOST_CHAT = "chat"
        const val ARG_THREAD_ID = "threadId"
        const val ROUTE_AGENT_DEMO = "agent_demo?$ARG_THREAD_ID={$ARG_THREAD_ID}"
        const val DEEPLINK_URI_PATTERN =
            "$DEEPLINK_SCHEME://$DEEPLINK_HOST_CHAT?$ARG_THREAD_ID={$ARG_THREAD_ID}"
        const val EXTRA_INSTRUMENTATION_ERROR = "EXTRA_INSTRUMENTATION_ERROR"
        const val ROUTE_DEBUGGING =
            "debugging?${DebuggingViewModel.ARG_PACKAGE}={${DebuggingViewModel.ARG_PACKAGE}}" +
                "&${DebuggingViewModel.ARG_FUNCTION}={${DebuggingViewModel.ARG_FUNCTION}}"
        const val ROUTE_FUNCTION_DETAIL =
            "settings/tools/function?${FunctionDetailViewModel.ARG_PACKAGE}={${FunctionDetailViewModel.ARG_PACKAGE}}" +
                "&${FunctionDetailViewModel.ARG_FUNCTION}={${FunctionDetailViewModel.ARG_FUNCTION}}"
        const val ROUTE_DIAGNOSTICS = "settings/diagnostics"
        const val ROUTE_DIAGNOSTICS_RUN = "settings/diagnostics/run?${DiagnosticsRunViewModel.ARG_ID}={${DiagnosticsRunViewModel.ARG_ID}}"
        const val ROUTE_PROVIDER_EDITOR =
            "settings/provider?${ProviderEditorViewModel.ARG_PROFILE_ID}={${ProviderEditorViewModel.ARG_PROFILE_ID}}" +
                "&${ProviderEditorViewModel.ARG_NEW_TYPE}={${ProviderEditorViewModel.ARG_NEW_TYPE}}"

        /** The route that opens the Debugging tab on [function], expanded and ready to run by hand. */
        fun debuggingRoute(function: ToolRef): String =
            "debugging?${DebuggingViewModel.ARG_PACKAGE}=${Uri.encode(function.packageName)}" +
                "&${DebuggingViewModel.ARG_FUNCTION}=${Uri.encode(function.functionId)}"

        /** The route that opens the details of [function]; ids such as `AppFunctions#send` hold a `#`, so they are encoded. */
        fun functionDetailRoute(function: ToolRef): String =
            "settings/tools/function?${FunctionDetailViewModel.ARG_PACKAGE}=${Uri.encode(function.packageName)}" +
                "&${FunctionDetailViewModel.ARG_FUNCTION}=${Uri.encode(function.functionId)}"

        /** The route that opens the details of the diagnostics run [correlationId]. */
        fun diagnosticsRunRoute(correlationId: String): String =
            "settings/diagnostics/run?${DiagnosticsRunViewModel.ARG_ID}=${Uri.encode(correlationId)}"

        /** The route that opens the profile editor on an existing [profileId], or on a new profile of [newType]. */
        fun providerEditorRoute(
            profileId: String? = null,
            newType: String? = null,
        ): String {
            val arguments =
                listOfNotNull(
                    profileId?.let { "${ProviderEditorViewModel.ARG_PROFILE_ID}=${Uri.encode(it)}" },
                    newType?.let { "${ProviderEditorViewModel.ARG_NEW_TYPE}=${Uri.encode(it)}" },
                )
            return "settings/provider?${arguments.joinToString("&")}"
        }

        /**
         * Creates an [Intent] that brings [MainActivity] to the foreground on the chat screen,
         * optionally selecting [threadId].
         */
        fun createOpenChatIntent(
            context: Context,
            threadId: String? = null,
        ): Intent {
            val uriBuilder =
                Uri.Builder()
                    .scheme(DEEPLINK_SCHEME)
                    .authority(DEEPLINK_HOST_CHAT)
            if (!threadId.isNullOrBlank()) {
                uriBuilder.appendQueryParameter(ARG_THREAD_ID, threadId)
            }
            return Intent(Intent.ACTION_VIEW, uriBuilder.build())
                .setClass(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }
}

/**
 * The main composable screen of the application, setting up the navigation host and bottom bar.
 *
 * @param viewModel The view model for this screen.
 */
@Composable
fun MainScreen(
    onCloseApp: () -> Unit,
    viewModel: MainViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activity = LocalActivity.current as? ComponentActivity

    LaunchedEffect(activity, navController) {
        navigateToChatIfRequested(navController, activity?.intent)
    }

    DisposableEffect(activity, navController) {
        val listener =
            Consumer<Intent> { newIntent ->
                activity?.intent = newIntent
                navigateToChatIfRequested(navController, newIntent)
            }
        activity?.addOnNewIntentListener(listener)
        onDispose { activity?.removeOnNewIntentListener(listener) }
    }

    val items = listOf("debugging", "agent_demo", "settings")
    val icons = listOf(Icons.Default.Terminal, Icons.Default.PlayCircle, Icons.Default.Settings)
    val labels =
        listOf(
            stringResource(R.string.nav_debug),
            stringResource(R.string.nav_agent_demo),
            stringResource(R.string.nav_settings),
        )

    if (uiState.showDialog) {
        when (uiState.appStatus) {
            AppStatus.NotSupported -> {
                StatusWarningDialog(
                    title = stringResource(R.string.dialog_not_supported_title),
                    message = stringResource(R.string.dialog_not_supported_message),
                    isError = true,
                    onDismiss = onCloseApp,
                )
            }
            AppStatus.PermissionMissing -> {
                StatusWarningDialog(
                    title = stringResource(R.string.dialog_permission_missing_title),
                    message = stringResource(R.string.dialog_permission_missing_message),
                    isError = true,
                    onDismiss = onCloseApp,
                )
            }
            is AppStatus.InstrumentationFailed -> {
                StatusWarningDialog(
                    title = stringResource(R.string.dialog_instrumentation_failed_title),
                    message = stringResource(R.string.dialog_instrumentation_failed_message),
                    isError = true,
                    onDismiss = onCloseApp,
                )
            }
            else -> {}
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        bottomBar = {
            NavigationBar {
                val navBackStackEntry by navController.currentBackStackEntryAsState()
                val currentDestination = navBackStackEntry?.destination
                items.forEachIndexed { index, screen ->
                    NavigationBarItem(
                        icon = { Icon(icons[index], contentDescription = labels[index]) },
                        label = { Text(labels[index]) },
                        selected =
                            currentDestination?.hierarchy?.any {
                                it.route?.startsWith(screen) == true
                            } == true,
                        onClick = {
                            navController.navigate(screen) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = MainActivity.ROUTE_DEBUGGING,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
        ) {
            composable(
                route = MainActivity.ROUTE_DEBUGGING,
                arguments =
                    listOf(
                        navArgument(DebuggingViewModel.ARG_PACKAGE) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument(DebuggingViewModel.ARG_FUNCTION) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
            ) { DebuggingScreen() }
            composable(
                route = MainActivity.ROUTE_AGENT_DEMO,
                arguments =
                    listOf(
                        navArgument(MainActivity.ARG_THREAD_ID) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                deepLinks =
                    listOf(navDeepLink { uriPattern = MainActivity.DEEPLINK_URI_PATTERN }),
            ) {
                AgentDemoScreen()
            }
            composable("settings") {
                SettingsScreen(
                    onNavigateToConnectedApps = { navController.navigate("connected_apps") },
                    onNavigateToToolExposure = { navController.navigate("tool_exposure") },
                    onNavigateToDataSharing = { navController.navigate("data_sharing") },
                    onNavigateToDiagnostics = { navController.navigate(MainActivity.ROUTE_DIAGNOSTICS) },
                    onEditProvider = { profileId -> navController.navigate(MainActivity.providerEditorRoute(profileId = profileId)) },
                    onAddProvider = { type -> navController.navigate(MainActivity.providerEditorRoute(newType = type.name)) },
                )
            }
            composable(
                route = MainActivity.ROUTE_PROVIDER_EDITOR,
                arguments =
                    listOf(
                        navArgument(ProviderEditorViewModel.ARG_PROFILE_ID) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument(ProviderEditorViewModel.ARG_NEW_TYPE) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
            ) {
                ProviderEditorScreen(
                    onClose = { navController.popBackStack() },
                    onOpenProfile = { profileId ->
                        navController.navigate(MainActivity.providerEditorRoute(profileId = profileId)) {
                            popUpTo(MainActivity.ROUTE_PROVIDER_EDITOR) { inclusive = true }
                        }
                    },
                )
            }
            composable("connected_apps") {
                ConnectedAppsScreen(onBack = { navController.popBackStack() })
            }
            composable("data_sharing") {
                DataSharingPolicyScreen(onBack = { navController.popBackStack() })
            }
            composable(MainActivity.ROUTE_DIAGNOSTICS) {
                DiagnosticsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenRun = { navController.navigate(MainActivity.diagnosticsRunRoute(it)) },
                )
            }
            composable(
                route = MainActivity.ROUTE_DIAGNOSTICS_RUN,
                arguments = listOf(navArgument(DiagnosticsRunViewModel.ARG_ID) { type = NavType.StringType }),
            ) {
                DiagnosticsRunScreen(onBack = { navController.popBackStack() })
            }
            composable("tool_exposure") {
                ToolExposureScreen(
                    onBack = { navController.popBackStack() },
                    onOpenFunction = { navController.navigate(MainActivity.functionDetailRoute(it)) },
                )
            }
            composable(
                route = MainActivity.ROUTE_FUNCTION_DETAIL,
                arguments =
                    listOf(
                        navArgument(FunctionDetailViewModel.ARG_PACKAGE) { type = NavType.StringType },
                        navArgument(FunctionDetailViewModel.ARG_FUNCTION) { type = NavType.StringType },
                    ),
            ) {
                FunctionDetailScreen(
                    onBack = { navController.popBackStack() },
                    onTestFunction = { function ->
                        navController.navigate(MainActivity.debuggingRoute(function)) {
                            popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
    }
}

private fun navigateToChatIfRequested(
    navController: NavHostController,
    intent: Intent?,
) {
    val deepLinkUri =
        intent?.data?.takeIf {
            it.scheme == MainActivity.DEEPLINK_SCHEME && it.host == MainActivity.DEEPLINK_HOST_CHAT
        } ?: return
    val threadId = deepLinkUri.getQueryParameter(MainActivity.ARG_THREAD_ID)
    intent.data = null

    val route =
        if (!threadId.isNullOrEmpty()) {
            "agent_demo?${MainActivity.ARG_THREAD_ID}=${Uri.encode(threadId)}"
        } else {
            "agent_demo"
        }

    navController.navigate(route) {
        popUpTo(navController.graph.findStartDestination().id) {
            saveState = true
        }
        launchSingleTop = true
    }
    if (!threadId.isNullOrEmpty()) {
        navController.currentBackStackEntry
            ?.savedStateHandle
            ?.set(MainActivity.ARG_THREAD_ID, threadId)
    }
}
