/*
 * Copyright (C) 2025-2026 AxionOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.android.axion.axthemestore.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.axion.axthemestore.R
import com.android.axion.axthemestore.viewmodel.ThemeStoreViewModel

private const val CATEGORY_SIGNAL = "android.theme.customization.signal_icon"
private const val CATEGORY_WIFI = "android.theme.customization.wifi_icon"
private const val CATEGORY_BATTERY = "android.theme.customization.battery_style"
private const val KEY_BATTERY_STYLE = "status_bar_battery_style"
private const val KEY_BATTERY_PERCENT = "status_bar_show_battery_percent"

private fun getLineageSystemInt(context: Context, key: String, defaultValue: Int): Int {
    return try {
        val uri = Uri.parse("content://lineagesettings/system")
        val result = context.contentResolver.call(uri, "GET_system", key, null)
        result?.getString("value")?.toIntOrNull() ?: defaultValue
    } catch (_: Throwable) {
        defaultValue
    }
}

private fun putLineageSystemInt(context: Context, key: String, value: Int) {
    try {
        val uri = Uri.parse("content://lineagesettings/system")
        val args = Bundle().apply {
            putString(Settings.NameValueTable.VALUE, value.toString())
        }
        context.contentResolver.call(uri, "PUT_system", key, args)
    } catch (_: Throwable) {
    }
}

data class OverlayPackItem(
    val packageName: String,
    val label: String,
    val isActive: Boolean,
    val icon: Drawable?,
    val previewResPrefix: String = ""
)

@Composable
fun SystemThemePackagesScreen(
    viewModel: ThemeStoreViewModel,
    onCreateTheme: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEs = remember { java.util.Locale.getDefault().language.equals("es", ignoreCase = true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = remember(isEs) {
        if (isEs) listOf("Señal", "Wi-Fi", "Batería") else listOf("Signal", "Wi-Fi", "Battery")
    }

    var signalPacks by remember { mutableStateOf<List<OverlayPackItem>>(emptyList()) }
    var wifiPacks by remember { mutableStateOf<List<OverlayPackItem>>(emptyList()) }
    var batteryPacks by remember { mutableStateOf<List<OverlayPackItem>>(emptyList()) }
    var nativeBatteryStyle by remember {
        mutableIntStateOf(getLineageSystemInt(context, KEY_BATTERY_STYLE, 0))
    }
    var batteryPercentMode by remember {
        mutableIntStateOf(getLineageSystemInt(context, KEY_BATTERY_PERCENT, 0))
    }

    val previewMap = remember {
        val map = mutableMapOf<String, String>()
        try {
            val entries = context.resources.getStringArray(R.array.overlay_preview_map)
            for (entry in entries) {
                val parts = entry.split("|", limit = 2)
                if (parts.size == 2) map[parts[0]] = parts[1]
            }
        } catch (_: Exception) {}
        map
    }

    fun resolvePreviewPrefix(pkg: String, category: String): String {
        previewMap[pkg]?.let { return it }
        if (category == CATEGORY_SIGNAL && pkg.startsWith("org.custom.overlay.signal.")) {
            val shortName = pkg.removePrefix("org.custom.overlay.signal.").removeSuffix(".systemui")
            return "preview_${shortName}signal"
        }
        if (category == CATEGORY_WIFI && pkg.startsWith("org.custom.overlay.wifi.")) {
            val shortName = pkg.removePrefix("org.custom.overlay.wifi.").removeSuffix(".systemui")
            return "preview_${shortName}wifi"
        }
        return ""
    }

    fun loadCategoryPacks(category: String): List<OverlayPackItem> {
        val proxy = viewModel.getThemeEngineProxy()
        val pm = context.packageManager
        val activePkg = proxy.getCategoryTheme(category)
        return proxy.getAvailableOverlays(category).mapNotNull { pkg ->
            try {
                val ai = pm.getApplicationInfo(pkg, 0)
                OverlayPackItem(
                    packageName = pkg,
                    label = ai.loadLabel(pm).toString(),
                    isActive = pkg == activePkg,
                    icon = try { pm.getApplicationIcon(pkg) } catch (_: Exception) { null },
                    previewResPrefix = resolvePreviewPrefix(pkg, category)
                )
            } catch (_: Exception) { null }
        }.sortedBy { it.label.lowercase() }
    }

    fun refreshPacks() {
        signalPacks = loadCategoryPacks(CATEGORY_SIGNAL)
        wifiPacks = loadCategoryPacks(CATEGORY_WIFI)
        batteryPacks = loadCategoryPacks(CATEGORY_BATTERY)
    }

    LaunchedEffect(Unit) { refreshPacks() }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceBright,
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.system_themes_title),
                        fontWeight = FontWeight.Bold,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(title) }
                    )
                }
            }

            val packs = when (selectedTab) {
                0 -> signalPacks
                1 -> wifiPacks
                else -> batteryPacks
            }
            val category = when (selectedTab) {
                0 -> CATEGORY_SIGNAL
                1 -> CATEGORY_WIFI
                else -> CATEGORY_BATTERY
            }

            if (packs.isEmpty() && selectedTab != 2) {
                EmptyState()
            } else {
                val hasActiveBatteryOverlay = batteryPacks.any { it.isActive }
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedTab == 2) {
                        item(key = "native_battery_controls") {
                            NativeBatteryControlsCard(
                                isEs = isEs,
                                nativeStyle = nativeBatteryStyle,
                                hasOverlayActive = hasActiveBatteryOverlay,
                                percentMode = batteryPercentMode,
                                onSelectNativeStyle = { style ->
                                    nativeBatteryStyle = style
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            putLineageSystemInt(context, KEY_BATTERY_STYLE, style)
                                            val proxy = viewModel.getThemeEngineProxy()
                                            if (proxy.getCategoryTheme(CATEGORY_BATTERY) != null) {
                                                proxy.clearCategoryTheme(CATEGORY_BATTERY)
                                                proxy.notifyThemeChanged()
                                            }
                                        }
                                        refreshPacks()
                                    }
                                },
                                onSelectPercentMode = { mode ->
                                    batteryPercentMode = mode
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            putLineageSystemInt(context, KEY_BATTERY_PERCENT, mode)
                                        }
                                    }
                                },
                            )
                        }
                    }
                    items(packs, key = { it.packageName }) { item ->
                        OverlayPackCard(
                            item = item,
                            onApply = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        val proxy = viewModel.getThemeEngineProxy()
                                        proxy.setCategoryTheme(category, item.packageName)
                                        proxy.notifyThemeChanged()
                                    }
                                    refreshPacks()
                                }
                            },
                            onDisable = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        val proxy = viewModel.getThemeEngineProxy()
                                        proxy.clearCategoryTheme(category)
                                        proxy.notifyThemeChanged()
                                    }
                                    refreshPacks()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeBatteryControlsCard(
    isEs: Boolean,
    nativeStyle: Int,
    hasOverlayActive: Boolean,
    percentMode: Int,
    onSelectNativeStyle: (Int) -> Unit,
    onSelectPercentMode: (Int) -> Unit,
) {
    val styleOptions = remember(isEs) {
        if (isEs) {
            listOf(
                0 to "Por defecto",
                1 to "Circular",
                3 to "Circular punteado",
                2 to "Solo texto",
            )
        } else {
            listOf(
                0 to "Default",
                1 to "Circle",
                3 to "Dotted circle",
                2 to "Text only",
            )
        }
    }
    val percentOptions = remember(isEs) {
        if (isEs) {
            listOf(
                0 to "Oculto",
                1 to "Dentro del icono",
                2 to "Al lado",
            )
        } else {
            listOf(
                0 to "Hidden",
                1 to "Inside icon",
                2 to "Next to icon",
            )
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (isEs) "Estilos nativos de batería" else "Native battery styles",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                styleOptions.forEach { (value, label) ->
                    FilterChip(
                        selected = !hasOverlayActive && nativeStyle == value,
                        onClick = { onSelectNativeStyle(value) },
                        label = { Text(label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = if (isEs) "Porcentaje de batería" else "Battery percentage",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                percentOptions.forEach { (value, label) ->
                    FilterChip(
                        selected = percentMode == value,
                        onClick = { onSelectPercentMode(value) },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlayPackCard(
    item: OverlayPackItem,
    onApply: () -> Unit,
    onDisable: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (item.isActive)
                MaterialTheme.colorScheme.primaryContainer
            else
                MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = item.label, style = MaterialTheme.typography.titleMedium)
                    if (item.isActive) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.theme_applied),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                if (item.isActive) {
                    OutlinedButton(onClick = onDisable) {
                        Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.disable))
                    }
                } else {
                    FilledTonalButton(onClick = onApply) {
                        Text(stringResource(R.string.apply))
                    }
                }
            }

            if (item.previewResPrefix.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                PreviewRow(prefix = item.previewResPrefix)
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.Extension,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(text = stringResource(R.string.no_theme_packages), style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.no_theme_packages_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PreviewRow(prefix: String) {
    val context = LocalContext.current
    val resIds = (1..4).mapNotNull { i ->
        val id = context.resources.getIdentifier("${prefix}_$i", "drawable", context.packageName)
        if (id != 0) id else null
    }
    if (resIds.isEmpty()) return

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        resIds.forEach { resId ->
            Image(
                painter = androidx.compose.ui.res.painterResource(resId),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(
                    MaterialTheme.colorScheme.onSurface
                )
            )
        }
    }
}
