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
package com.example.appfunctions.agent.ui.screens.agentdemo

import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.rememberAsyncImagePainter
import com.example.appfunctions.agent.R
import com.example.appfunctions.agent.domain.appfunction.ConnectedAppInfo

/** Stateful composable for the Connected Apps screen. */
@Composable
fun ConnectedAppsScreen(
    onBack: () -> Unit,
    viewModel: ConnectedAppsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ConnectedAppsScreenContent(
        uiState = uiState,
        onBack = onBack,
        onToggleApp = { packageName, connected ->
            viewModel.setAppConnected(packageName, connected)
        },
        onShowAllInstalledChange = viewModel::setShowAllInstalled,
    )
}

/** Stateless composable for the Connected Apps screen. */
@Composable
fun ConnectedAppsScreenContent(
    uiState: ConnectedAppsUiState,
    onBack: () -> Unit,
    onToggleApp: (String, Boolean) -> Unit,
    onShowAllInstalledChange: (Boolean) -> Unit = {},
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Unspecified,
        topBar = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.connected_apps_back),
                    modifier = Modifier.clickable(role = Role.Button) { onBack() },
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = stringResource(id = R.string.connected_apps_title),
                    style = MaterialTheme.typography.headlineMedium,
                )
            }
        },
    ) { paddingValues ->
        Column(
            modifier =
                Modifier.fillMaxSize().padding(paddingValues).padding(horizontal = 24.dp),
        ) {
            LazyColumn {
                item(key = "show-all") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .toggleable(value = uiState.showAllInstalled, role = Role.Switch, onValueChange = onShowAllInstalledChange),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.connected_apps_show_all), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = stringResource(R.string.connected_apps_show_all_description),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Switch(checked = uiState.showAllInstalled, onCheckedChange = null)
                    }
                }
                items(
                    items = uiState.connectedApps,
                    key = { app -> app.packageName },
                ) { app ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .toggleable(value = app.isConnected, role = Role.Switch) { onToggleApp(app.packageName, it) },
                    ) {
                        AppIcon(app.icon)
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (!app.description.isNullOrEmpty()) {
                                Text(
                                    text = app.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(checked = app.isConnected, onCheckedChange = null)
                    }
                }
                if (uiState.showAllInstalled) {
                    item(key = "without-title") {
                        Text(
                            text = stringResource(R.string.connected_apps_without_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
                        )
                    }
                    items(items = uiState.otherApps, key = { app -> "other:${app.packageName}" }) { app ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            AppIcon(app.icon)
                            Spacer(modifier = Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = app.label, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = "${app.packageName} · ${stringResource(R.string.connected_apps_none)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(icon: Drawable?) {
    if (icon != null) {
        Image(painter = rememberAsyncImagePainter(icon), contentDescription = null, modifier = Modifier.size(40.dp))
    } else {
        Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

@Preview(showBackground = true)
@Composable
fun ConnectedAppsScreenPreview() {
    ConnectedAppsScreenContent(
        uiState =
            ConnectedAppsUiState(
                connectedApps =
                    listOf(
                        ConnectedAppInfo("com.example.app1", "App 1", null, true),
                        ConnectedAppInfo("com.example.app2", "App 2", null, false),
                    ),
            ),
        onBack = {},
        onToggleApp = { _, _ -> },
    )
}
