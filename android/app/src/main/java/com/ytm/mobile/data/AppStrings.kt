package com.ytm.mobile.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Single language option discovered dynamically from `assets/locales/<code >/app.ftl`.
 */
@Immutable
data class AppLanguageOption(
    val code: String,
    val nativeName: String,
)

/**
 * Immutable snapshot of localized strings loaded from root `/locales` Fluent catalogs.
 * Provided via [LocalAppStrings] at the root of [com.ytm.mobile.ui.YtmApp] so changing the
 * language in Settings re-renders the entire Compose UI immediately without restarting the app.
 */
@Immutable
class AppStrings(
    val effectiveLocaleCode: String,
    val selectedSettingCode: String,
    val systemResolvedLocaleCode: String,
    val availableLanguages: List<AppLanguageOption>,
    private val activeMessages: Map<String, String>,
    private val fallbackMessages: Map<String, String>,
) {
    /**
     * Resolves a Fluent message [key] in the active locale with automatic fallback to `en-US`,
     * interpolating `{ $var }` placeholders and evaluating Fluent plural/select blocks.
     */
    fun get(key: String, vararg args: Pair<String, Any?>): String {
        val raw = activeMessages[key] ?: fallbackMessages[key] ?: return key
        if (args.isEmpty() && !raw.contains('{')) return raw
        val argMap = if (args.isEmpty()) emptyMap() else args.toMap()
        return LocalizationManager.formatPattern(raw, argMap, effectiveLocaleCode)
    }

    /** Convenience plural lookup for messages using `{ $count -> [one] ... *[other] ... }`. */
    fun plural(key: String, count: Int, vararg extraArgs: Pair<String, Any?>): String {
        val combined = ArrayList<Pair<String, Any?>>(extraArgs.size + 1)
        combined.add("count" to count)
        extraArgs.forEach { combined.add(it) }
        return get(key, *combined.toTypedArray())
    }

    fun nativeNameFor(localeCode: String): String =
        availableLanguages.firstOrNull { it.code.equals(localeCode, ignoreCase = true) }?.nativeName
            ?: localeCode

    fun currentSelectionDisplayName(): String {
        return if (selectedSettingCode == LocalStorage.SYSTEM_LANGUAGE_CODE) {
            val sysName = nativeNameFor(systemResolvedLocaleCode)
            get("settings-language-system", "language" to sysName)
        } else {
            nativeNameFor(effectiveLocaleCode)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AppStrings) return false
        return effectiveLocaleCode == other.effectiveLocaleCode &&
            selectedSettingCode == other.selectedSettingCode &&
            systemResolvedLocaleCode == other.systemResolvedLocaleCode &&
            availableLanguages == other.availableLanguages &&
            activeMessages.size == other.activeMessages.size
    }

    override fun hashCode(): Int {
        var result = effectiveLocaleCode.hashCode()
        result = 31 * result + selectedSettingCode.hashCode()
        result = 31 * result + systemResolvedLocaleCode.hashCode()
        result = 31 * result + availableLanguages.hashCode()
        result = 31 * result + activeMessages.size
        return result
    }

    companion object {
        val Empty = AppStrings(
            effectiveLocaleCode = LocalizationManager.FALLBACK_LOCALE,
            selectedSettingCode = LocalStorage.SYSTEM_LANGUAGE_CODE,
            systemResolvedLocaleCode = LocalizationManager.FALLBACK_LOCALE,
            availableLanguages = emptyList(),
            activeMessages = emptyMap(),
            fallbackMessages = emptyMap(),
        )
    }
}

val LocalAppStrings: ProvidableCompositionLocal<AppStrings> =
    staticCompositionLocalOf { AppStrings.Empty }
