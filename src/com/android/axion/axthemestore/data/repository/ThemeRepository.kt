/*
 * Copyright (C) 2025 AxionOS Project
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

package com.android.axion.axthemestore.data.repository

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import java.util.Locale
import com.android.axion.axthemestore.data.model.Theme
import com.android.axion.axthemestore.data.model.ThemeCategory
import com.android.axion.axthemestore.data.model.ThemeComponent
import com.android.axion.axthemestore.data.model.ThemeOverlay
import com.android.axion.axthemestore.data.model.ThemesResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.android.axion.axthemestore.data.model.IconPack
import android.content.Intent
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ThemeRepository(private val context: Context) {

    companion object {
        private const val TAG = "ThemeRepository"
        private const val THEMES_REPO_BASE =
            "https://raw.githubusercontent.com/Aurora-AOSP/vendor_themes/cnb"
        private const val LEGACY_EVOX_REPO_BASE =
            "https://raw.githubusercontent.com/Evolution-X/vendor_themes/cnb"
        private const val THEMES_JSON_URL = "$THEMES_REPO_BASE/themes_v2.json"
        private const val CACHE_DURATION_MS = 0L
        private const val CACHE_FILE_NAME = "themes_cache.json"

        fun normalizeRepoUrl(url: String): String {
            if (url.startsWith(LEGACY_EVOX_REPO_BASE)) {
                return THEMES_REPO_BASE + url.removePrefix(LEGACY_EVOX_REPO_BASE)
            }
            return url
        }

        fun normalizeUiCategory(rawCategory: String): String = when (rawCategory) {
            "signal", "signal_icon", "android.theme.customization.signal_icon" -> "signal_icons"
            "wifi", "wifi_icon", "android.theme.customization.wifi_icon" -> "wifi_icons"
            "battery_style", "android.theme.customization.battery_style" -> "battery_style"
            "charging_animation", "android.theme.customization.charging_animation" -> "charging_animation"
            "back_gesture", "android.theme.customization.back_gesture" -> "back_gesture"
            "icon_pack", "icon_pack.android", "icon_pack.systemui",
            "android.theme.customization.icon_pack.android",
            "android.theme.customization.icon_pack.systemui" -> "icon_packs"
            else -> rawCategory
        }

        fun localizedCategoryName(categoryId: String, fallback: String): String {
            val isEs = Locale.getDefault().language.equals("es", ignoreCase = true)
            if (!isEs) return fallback
            return when (categoryId) {
                "signal_icons", "signal_icon" -> "Iconos de señal"
                "wifi_icons", "wifi_icon" -> "Iconos de Wi-Fi"
                "icon_packs" -> "Paquetes de iconos"
                "battery_style" -> "Estilos de batería"
                "charging_animation" -> "Animación de carga"
                "back_gesture" -> "Gesto Atrás"
                "local", "installed" -> "Instalados"
                "icon_themes" -> "Temas de iconos"
                else -> fallback
            }
        }

        private fun normalizedStyleKey(name: String, packageName: String, category: String): String {
            val cleaned = name.lowercase(Locale.ROOT)
                .replace("signal", "")
                .replace("wi-fi", "")
                .replace("wifi", "")
                .replace("battery", "")
                .replace("style", "")
                .replace("icons", "")
                .replace("icon", "")
                .replace("overlay", "")
                .replace(Regex("[^a-z0-9]"), "")
            if (cleaned.isNotEmpty()) return "$category:$cleaned"
            val pkgTail = packageName.removeSuffix(".systemui")
                .substringAfterLast('.')
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]"), "")
            return "$category:$pkgTail"
        }

        private val THEMEPICKER_CATEGORIES = setOf(
            "android.theme.customization.font",
            "android.theme.customization.adaptive_icon_shape",
            "android.theme.customization.icon_pack.android",
            "android.theme.customization.icon_pack.systemui",
            "android.theme.customization.icon_pack.settings",
            "android.theme.customization.icon_pack.launcher",
            "android.theme.customization.icon_pack.themepicker",
            "android.theme.customization.system_palette",
            "android.theme.customization.accent_color",
            "android.theme.customization.color_source",
            "android.theme.customization.lockscreen_clock_font",
            "android.theme.customization.settings",
            "android.theme.customization.qs_panel",
            "android.theme.customization.navbar",
            "android.theme.customization.hideclock",
            "android.theme.customization.smartspace",
            "android.theme.customization.smartspace_offset",
            "android.theme.customization.wallpaper",
        )
    }
    
    private var cachedResponse: ThemesResponse? = null
    private var lastFetchTime: Long = 0

    private val cacheFile: File
        get() = File(context.filesDir, CACHE_FILE_NAME)

    suspend fun fetchThemes(forceRefresh: Boolean = false): Result<ThemesResponse> {
        return withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (!forceRefresh && cachedResponse != null &&
                (now - lastFetchTime) < CACHE_DURATION_MS) {
                return@withContext Result.success(cachedResponse!!)
            }

            try {
                val urlWithCacheBust = "$THEMES_JSON_URL?t=$now"
                val url = URL(urlWithCacheBust)
                val connection = url.openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Cache-Control", "no-cache")
                }

                val responseCode = connection.responseCode
                if (responseCode != HttpURLConnection.HTTP_OK) {
                    return@withContext loadDiskCache()
                        ?.let { Result.success(it) }
                        ?: Result.failure(Exception("HTTP error: $responseCode"))
                }

                val jsonResponse = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()

                val response = parseThemesResponse(jsonResponse)
                cachedResponse = response
                lastFetchTime = now

                runCatching { cacheFile.writeText(jsonResponse) }
                    .onFailure { Log.w(TAG, "Failed to persist themes cache", it) }

                Log.d(TAG, "Fetched ${response.themes.size} themes")

                Result.success(response)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to fetch themes, trying disk cache", e)
                loadDiskCache()
                    ?.let { Result.success(it) }
                    ?: Result.failure(e)
            }
        }
    }

    private fun loadDiskCache(): ThemesResponse? {
        cachedResponse?.let { return it }
        val file = cacheFile
        if (!file.exists()) return null
        return runCatching {
            val response = parseThemesResponse(file.readText())
            cachedResponse = response
            Log.d(TAG, "Loaded ${response.themes.size} themes from disk cache")
            response
        }.getOrNull()
    }

    fun hasDiskCache(): Boolean = cachedResponse != null || cacheFile.exists()
    
    private fun parseThemesResponse(jsonStr: String): ThemesResponse {
        val json = JSONObject(jsonStr)
        val version = json.optInt("version", 0)
        val lastUpdated = json.optString("lastUpdated", "")
        
        val themes = mutableListOf<Theme>()
        val themesArr = json.optJSONArray("themes")
        if (themesArr != null) {
            for (i in 0 until themesArr.length()) {
                val themeObj = themesArr.getJSONObject(i)
                themes.add(parseTheme(themeObj))
            }
        }
        
        val categories = mutableListOf<ThemeCategory>()
        val catArr = json.optJSONArray("categories")
        if (catArr != null) {
            for (i in 0 until catArr.length()) {
                val catObj = catArr.getJSONObject(i)
                categories.add(ThemeCategory(
                   id = catObj.optString("id"),
                   name = catObj.optString("name"),
                   icon = catObj.optString("icon", "palette")
                ))
            }
        }

        val components = mutableListOf<ThemeComponent>()
        val compArr = json.optJSONArray("components")
        if (compArr != null) {
            for (i in 0 until compArr.length()) {
                val compObj = compArr.getJSONObject(i)
                components.add(ThemeComponent(
                    id = compObj.optString("id"),
                    name = compObj.optString("name"),
                    description = compObj.optString("description"),
                    targetPackage = compObj.optString("targetPackage"),
                    icon = compObj.optString("icon", "palette")
                ))
            }
        }

        return ThemesResponse(version, lastUpdated, themes, categories, components)
    }

    private fun parseTheme(json: JSONObject): Theme {
        val overlays = mutableListOf<ThemeOverlay>()
        val overlayArr = json.optJSONArray("overlays")
        if (overlayArr != null) {
            for (i in 0 until overlayArr.length()) {
                val obj = overlayArr.getJSONObject(i)
                
                val targets = mutableListOf<String>()
                val targetsArr = obj.optJSONArray("targets")
                if (targetsArr != null) {
                    for (j in 0 until targetsArr.length()) {
                        targets.add(targetsArr.getString(j))
                    }
                }
                
                overlays.add(ThemeOverlay(
                    componentId = obj.optString("componentId"),
                    packageName = obj.optString("packageName"),
                    targetPackage = obj.optString("targetPackage"),
                    targets = targets,
                    downloadUrl = normalizeRepoUrl(obj.optString("downloadUrl")),
                    fileSize = obj.optLong("fileSize", 0),
                    enabled = obj.optBoolean("enabled", true)
                ))
            }
        }
        
        val tags = mutableListOf<String>()
        val tagsArr = json.optJSONArray("tags")
        if (tagsArr != null) {
            for (i in 0 until tagsArr.length()) {
                tags.add(tagsArr.getString(i))
            }
        }
        
        val previews = mutableListOf<String>()
        val prevArr = json.optJSONArray("previewImages")
        if (prevArr != null) {
            for (i in 0 until prevArr.length()) {
                previews.add(normalizeRepoUrl(prevArr.getString(i)))
            }
        }

        val rawIsUnified = json.optBoolean("isUnified", false)
        val effectiveUnified = rawIsUnified && (
            overlays.size > 1 || (overlays.firstOrNull()?.targets?.size ?: 0) > 1
        )
        return Theme(
            id = json.optString("id"),
            name = json.optString("name"),
            description = json.optString("description"),
            author = json.optString("author"),
            version = json.optString("version"),
            versionCode = json.optInt("versionCode"),
            minSdk = json.optInt("minSdk", 31),
            previewImages = previews,
            category = normalizeUiCategory(json.optString("category")),
            pack = json.optString("pack").takeIf { it.isNotEmpty() },
            tags = tags,
            overlays = overlays,
            isUnified = effectiveUnified,
            supportsRegionSampling = json.optBoolean("supportsRegionSampling", false)
        )
    }
    
    suspend fun getThemes(forceRefresh: Boolean = false): Result<List<Theme>> {
        return fetchThemes(forceRefresh).map { it.themes }
    }
    
    suspend fun getCategories(forceRefresh: Boolean = false): Result<List<ThemeCategory>> {
        return fetchThemes(forceRefresh).map { it.categories }
    }
    
    suspend fun getThemesByCategory(
        categoryId: String, 
        forceRefresh: Boolean = false
    ): Result<List<Theme>> {
        return getThemes(forceRefresh).map { themes ->
            themes.filter { it.category == categoryId }
        }
    }
    
    suspend fun searchThemes(
        query: String, 
        forceRefresh: Boolean = false
    ): Result<List<Theme>> {
        return getThemes(forceRefresh).map { themes ->
            val lowerQuery = query.lowercase()
            themes.filter { theme ->
                theme.name.lowercase().contains(lowerQuery) ||
                theme.description.lowercase().contains(lowerQuery) ||
                theme.author.lowercase().contains(lowerQuery) ||
                theme.tags.any { it.lowercase().contains(lowerQuery) }
            }
        }
    }
    
    fun getInstalledVersionCode(packageName: String): Int? {
        return try {
            val packageInfo = context.packageManager.getPackageInfo(packageName, 0)
            packageInfo.longVersionCode.toInt()
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }
    
    fun isThemeInstalled(packageName: String): Boolean {
        return getInstalledVersionCode(packageName) != null
    }

    fun isSystemPackage(packageName: String): Boolean {
        return try {
            val ai = context.packageManager.getApplicationInfo(packageName, 0)
            (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Merges remote store themes with locally installed overlays while preventing
     * duplicate entries (e.g. CustomOS preinstalled signal/wifi/battery RROs vs
     * identical downloadable items from the remote catalog).
     */
    fun mergeAndDeduplicateThemes(storeThemes: List<Theme>, localThemes: List<Theme>): List<Theme> {
        val localKeys = HashSet<String>()
        val localPackages = HashSet<String>()
        for (local in localThemes) {
            val pkg = local.overlays.firstOrNull()?.packageName ?: ""
            if (pkg.isNotEmpty()) localPackages.add(pkg)
            localKeys.add(normalizedStyleKey(local.name, pkg, local.category))
        }

        val keptStore = storeThemes.filter { store ->
            val pkg = store.overlays.firstOrNull()?.packageName ?: ""
            if (pkg in localPackages) return@filter false
            // If the user explicitly installed this remote package, always keep it
            if (store.overlays.any { isThemeInstalled(it.packageName) }) return@filter true
            val key = normalizedStyleKey(store.name, pkg, store.category)
            key !in localKeys
        }

        val seenKeys = HashSet<String>()
        val combined = ArrayList<Theme>(localThemes.size + keptStore.size)
        for (theme in localThemes + keptStore) {
            val pkg = theme.overlays.firstOrNull()?.packageName ?: ""
            val key = "${theme.category}:${pkg.ifEmpty { theme.id }}"
            if (seenKeys.add(key)) {
                combined.add(theme)
            }
        }
        return combined
    }
    
    fun clearCache() {
        cachedResponse = null
        lastFetchTime = 0
    }
    
    fun getInstalledThirdPartyThemes(storeThemePackages: Set<String>): List<Theme> {
        val themes = mutableListOf<Theme>()
        
        try {
            val pm = context.packageManager
            val installedPackages = pm.getInstalledPackages(PackageManager.GET_META_DATA)
            val installedPackageNames = installedPackages.map { it.packageName }.toSet()
            
            for (packageInfo in installedPackages) {
                val packageName = packageInfo.packageName
                
                if (storeThemePackages.contains(packageName)) continue
                
                if (packageInfo.applicationInfo?.enabled == false) continue
                
                val overlayCategory = packageInfo.overlayCategory
                val isRroTheme = packageInfo.isOverlayPackage() &&
                        overlayCategory != null &&
                        overlayCategory.startsWith("android.theme.customization.") &&
                        overlayCategory !in THEMEPICKER_CATEGORIES
                // Skip companion .systemui overlays when their base android overlay is installed
                if (isRroTheme && packageName.endsWith(".systemui") &&
                        packageName.removeSuffix(".systemui") in installedPackageNames) {
                    continue
                }
                val isAxionTheme = isThemePackage(packageInfo.applicationInfo?.metaData)

                if (isRroTheme || isAxionTheme) {
                    val appInfo = packageInfo.applicationInfo
                    val appLabel = appInfo?.let {
                        pm.getApplicationLabel(it).toString()
                    } ?: packageName

                    val theme = if (isRroTheme) {
                        val componentId = overlayCategory!!.removePrefix("android.theme.customization.")
                        val uiCategory = normalizeUiCategory(componentId)
                        val isSystem = ((appInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0
                        val isEs = Locale.getDefault().language.equals("es", ignoreCase = true)
                        Theme(
                            id = "local_$packageName",
                            name = appLabel,
                            description = if (isSystem) {
                                if (isEs) "Preinstalado en CustomOS" else "Built into CustomOS"
                            } else {
                                if (isEs) "Tema instalado localmente" else "Locally installed theme overlay"
                            },
                            author = if (isSystem) "CustomOS" else if (isEs) "Local" else "Third-party",
                            version = packageInfo.versionName ?: "1.0",
                            versionCode = packageInfo.longVersionCode.toInt(),
                            minSdk = packageInfo.applicationInfo?.minSdkVersion ?: 31,
                            previewImages = emptyList(),
                            category = uiCategory,
                            tags = listOf(localizedCategoryName(uiCategory, uiCategory)),
                            overlays = listOf(
                                ThemeOverlay(
                                    componentId = overlayCategory,
                                    packageName = packageName,
                                    targetPackage = packageInfo.overlayTarget ?: "",
                                    targets = listOf(overlayCategory),
                                    downloadUrl = "",
                                    fileSize = 0,
                                    enabled = true
                                )
                            ),
                            isUnified = false
                        )
                    } else {
                        val targets = getThemeTargets(packageInfo.applicationInfo?.metaData)
                        val iconThemeTargets = setOf(
                            "wifi", "signal",
                            "android", "systemui", "systemui_icons",
                            "settings", "com.android.settings",
                            "framework", "framework-res"
                        )
                        val isIconTheme = targets.isNotEmpty() && targets.all { target ->
                            iconThemeTargets.any { it.equals(target, ignoreCase = true) }
                        }
                        val category = if (isIconTheme) "icon_themes" else "local"
                        Theme(
                            id = "local_$packageName",
                            name = appLabel,
                            description = "Manually installed theme package",
                            author = "Third-party",
                            version = packageInfo.versionName ?: "1.0",
                            versionCode = packageInfo.longVersionCode.toInt(),
                            minSdk = packageInfo.applicationInfo?.minSdkVersion ?: 31,
                            previewImages = emptyList(),
                            category = category,
                            tags = if (isIconTheme) listOf("icons", "local", "third-party") else listOf("local", "third-party"),
                            overlays = listOf(
                                ThemeOverlay(
                                    componentId = "unified",
                                    packageName = packageName,
                                    targetPackage = "",
                                    targets = targets,
                                    downloadUrl = "",
                                    fileSize = 0,
                                    enabled = true
                                )
                            ),
                            isUnified = true
                        )
                    }
                    themes.add(theme)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to scan for third-party themes", e)
        }
        
        return themes
    }
    
    private fun isThemePackage(metaData: android.os.Bundle?): Boolean {
        return metaData?.containsKey("axion_theme") == true
    }
    
    private fun getThemeTargets(metaData: android.os.Bundle?): List<String> {
        if (metaData == null) return listOf("android", "systemui")
        
        val targetsString = metaData.getString("axion_theme")
        if (!targetsString.isNullOrBlank()) {
            return targetsString.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        }
        
        return listOf("android", "systemui")
    }
    
    suspend fun getInstalledIconPacks(): List<IconPack> = withContext(Dispatchers.IO) {
        val iconPacks = mutableListOf<IconPack>()
        val pm = context.packageManager
        
        val intentActions = listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "com.anddoes.launcher.THEME",
            "ginlemon.smartlauncher.THEMES"
        )
        
        val seenPackages = mutableSetOf<String>()
        
        for (action in intentActions) {
            val intent = Intent(action)
            val formatList = pm.queryIntentActivities(intent, PackageManager.GET_META_DATA)
            
            android.util.Log.d("ThemeRepository", "Icon pack query for action $action found ${formatList.size} packages")
            
            for (resolveInfo in formatList) {
                val packageName = resolveInfo.activityInfo.packageName
                if (packageName !in seenPackages) {
                    try {
                        val appInfo = pm.getApplicationInfo(packageName, 0)
                        val label = pm.getApplicationLabel(appInfo).toString()
                        val icon = pm.getApplicationIcon(appInfo)
                        
                        iconPacks.add(IconPack(packageName, label, icon))
                        seenPackages.add(packageName)
                        android.util.Log.d("ThemeRepository", "Added icon pack: $label ($packageName)")
                    } catch (e: Exception) {
                        android.util.Log.e("ThemeRepository", "Failed to load icon pack $packageName", e)
                    }
                }
            }
        }
        
        android.util.Log.d("ThemeRepository", "Total icon packs found: ${iconPacks.size}")
        
        val sortedPacks = iconPacks.sortedBy { it.label }
        
        listOf(IconPack("", "System Default", null)) + sortedPacks
    }
    
}
