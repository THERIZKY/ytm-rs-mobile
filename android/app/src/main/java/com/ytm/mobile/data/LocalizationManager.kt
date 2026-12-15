package com.ytm.mobile.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Loads Mozilla Fluent (`.ftl`) translation catalogs directly from `assets/locales/`
 * (automatically synced from the repository's root `/locales` directory by Gradle).
 *
 * - Auto-discovers every language directory at runtime without hardcoded lists.
 * - Parses `.ftl` messages, `{ $var }` interpolation, and nested Fluent plural/select blocks.
 * - Always falls back to `en-US` for any key missing in another language.
 */
object LocalizationManager {
    const val FALLBACK_LOCALE = "en-US"
    private const val ASSETS_ROOT = "locales"

    @Volatile
    private var discoveredLanguages: List<AppLanguageOption>? = null

    private val catalogCache = ConcurrentHashMap<String, Map<String, String>>()

    /**
     * Synchronous quick bootstrap (used once in `remember` on cold start so frame 1 never flashes raw keys).
     */
    fun loadInitialSync(context: Context, selectedSettingCode: String = LocalStorage.SYSTEM_LANGUAGE_CODE): AppStrings {
        val appContext = context.applicationContext
        val languages = getAvailableLanguagesSync(appContext)
        val systemCode = resolveSystemLocale(languages)
        val effectiveCode = resolveEffectiveLocale(selectedSettingCode, systemCode, languages)
        val fallback = loadCatalogSync(appContext, FALLBACK_LOCALE)
        val active = if (effectiveCode == FALLBACK_LOCALE) fallback else loadCatalogSync(appContext, effectiveCode)
        return AppStrings(
            effectiveLocaleCode = effectiveCode,
            selectedSettingCode = selectedSettingCode,
            systemResolvedLocaleCode = systemCode,
            availableLanguages = languages,
            activeMessages = active,
            fallbackMessages = fallback,
        )
    }

    suspend fun loadStrings(context: Context, selectedSettingCode: String): AppStrings =
        withContext(Dispatchers.IO) {
            loadInitialSync(context, selectedSettingCode)
        }

    fun getAvailableLanguagesSync(context: Context): List<AppLanguageOption> {
        discoveredLanguages?.let { return it }
        val appContext = context.applicationContext
        val dirs = runCatching { appContext.assets.list(ASSETS_ROOT).orEmpty().toList() }
            .getOrDefault(emptyList())
            .filter { code ->
                runCatching { appContext.assets.list("$ASSETS_ROOT/$code")?.any { it.endsWith(".ftl") } == true }
                    .getOrDefault(false)
            }

        val options = dirs.map { code ->
            val nativeName = readNativeLanguageName(appContext, code)
                ?: Locale.forLanguageTag(code).let { loc ->
                    loc.getDisplayName(loc).replaceFirstChar { it.titlecase(loc) }.ifBlank { code }
                }
            AppLanguageOption(code = code, nativeName = nativeName)
        }.sortedWith(
            compareBy<AppLanguageOption> {
                when (it.code) {
                    "en-US" -> 0
                    "id-ID" -> 1
                    else -> 2
                }
            }.thenBy { it.nativeName.lowercase(Locale.ROOT) },
        )

        discoveredLanguages = options
        return options
    }

    private fun readNativeLanguageName(context: Context, localeCode: String): String? {
        return runCatching {
            context.assets.open("$ASSETS_ROOT/$localeCode/app.ftl").bufferedReader(Charsets.UTF_8).use { reader ->
                reader.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("language-name") && it.contains('=') }
                    ?.substringAfter('=')
                    ?.trim()
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    private fun resolveSystemLocale(available: List<AppLanguageOption>): String {
        val device = Locale.getDefault()
        // Android JVM reports legacy ISO codes ("in" for Indonesian, "iw" for Hebrew, "ji" for Yiddish)
        val rawLang = when (val l = device.language.lowercase(Locale.ROOT)) {
            "in" -> "id"
            "iw" -> "he"
            "ji" -> "yi"
            else -> l
        }
        val region = device.country.uppercase(Locale.ROOT)
        val script = device.script.lowercase(Locale.ROOT)

        if (rawLang == "zh") {
            val target = if (script == "hant" || region in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            available.firstOrNull { it.code.equals(target, ignoreCase = true) }?.let { return it.code }
        }

        if (region.isNotBlank()) {
            val exact = "$rawLang-$region"
            available.firstOrNull { it.code.equals(exact, ignoreCase = true) }?.let { return it.code }
        }

        available.firstOrNull { opt ->
            opt.code.substringBefore('-').equals(rawLang, ignoreCase = true)
        }?.let { return it.code }

        return available.firstOrNull { it.code.equals(FALLBACK_LOCALE, ignoreCase = true) }?.code
            ?: available.firstOrNull()?.code
            ?: FALLBACK_LOCALE
    }

    private fun resolveEffectiveLocale(
        selectedSettingCode: String,
        systemResolvedCode: String,
        available: List<AppLanguageOption>,
    ): String {
        if (selectedSettingCode == LocalStorage.SYSTEM_LANGUAGE_CODE || selectedSettingCode.isBlank()) {
            return systemResolvedCode
        }
        available.firstOrNull { it.code.equals(selectedSettingCode, ignoreCase = true) }?.let {
            return it.code
        }
        val base = selectedSettingCode.substringBefore('-').substringBefore('_')
        available.firstOrNull { it.code.substringBefore('-').equals(base, ignoreCase = true) }?.let {
            return it.code
        }
        return systemResolvedCode
    }

    private fun loadCatalogSync(context: Context, localeCode: String): Map<String, String> {
        catalogCache[localeCode]?.let { return it }
        val files = runCatching { context.assets.list("$ASSETS_ROOT/$localeCode").orEmpty().toList() }
            .getOrDefault(emptyList())
            .filter { it.endsWith(".ftl") }
            .sorted()

        val merged = HashMap<String, String>(1024)
        for (fileName in files) {
            runCatching {
                context.assets.open("$ASSETS_ROOT/$localeCode/$fileName")
                    .bufferedReader(Charsets.UTF_8)
                    .use { reader ->
                        parseFtlInto(reader.readText(), merged)
                    }
            }
        }
        catalogCache[localeCode] = merged
        return merged
    }

    /**
     * Parses a Mozilla Fluent `.ftl` file into `id -> pattern` entries, preserving single-line
     * and multiline values — including plural/select blocks whose closing `}` sits at column 0
     * with zero indentation.
     */
    internal fun parseFtlInto(source: String, out: MutableMap<String, String>) {
        var currentKey: String? = null
        val currentLines = ArrayList<String>(4)
        var braceDepth = 0

        fun flush() {
            val key = currentKey ?: return
            val value = if (currentLines.size == 1) {
                currentLines[0].trim()
            } else {
                // Trim leading/trailing blank lines and preserve internal structure for select blocks
                val firstNonBlank = currentLines.indexOfFirst { it.isNotBlank() }
                val lastNonBlank = currentLines.indexOfLast { it.isNotBlank() }
                if (firstNonBlank < 0) {
                    ""
                } else {
                    currentLines.subList(firstNonBlank, lastNonBlank + 1)
                        .joinToString("\n") { it.trimEnd() }
                        .trim()
                }
            }
            if (value.isNotEmpty()) {
                out[key] = value
            }
            currentKey = null
            currentLines.clear()
            braceDepth = 0
        }

        for (rawLine in source.lineSequence()) {
            val line = rawLine.removeSuffix("\r")
            val trimmed = line.trimStart()

            // While inside an open `{ ... }` Fluent expression (such as a `{ $count -> ... }`
            // selector block whose closing `}` sits at column 0), every line belongs to the
            // current message regardless of indentation.
            if (currentKey != null && braceDepth > 0) {
                currentLines.add(line)
                braceDepth = (braceDepth + braceDelta(line)).coerceAtLeast(0)
                continue
            }

            if (trimmed.startsWith("#")) {
                flush()
                continue
            }
            if (line.isBlank()) {
                if (currentKey != null) {
                    currentLines.add("")
                }
                continue
            }
            val startsWithIndent = line[0] == ' ' || line[0] == '\t'
            if (!startsWithIndent) {
                val eqIndex = line.indexOf('=')
                if (eqIndex > 0) {
                    val candidateKey = line.substring(0, eqIndex).trim()
                    if (isValidFluentId(candidateKey)) {
                        flush()
                        currentKey = candidateKey
                        val inlineValue = line.substring(eqIndex + 1).trimStart()
                        if (inlineValue.isNotEmpty()) {
                            currentLines.add(inlineValue)
                            braceDepth = braceDelta(inlineValue).coerceAtLeast(0)
                        }
                        continue
                    }
                }
                flush()
            } else if (currentKey != null) {
                if (trimmed.startsWith(".") && trimmed.contains('=')) {
                    flush()
                    continue
                }
                currentLines.add(line)
                braceDepth = (braceDepth + braceDelta(line)).coerceAtLeast(0)
            }
        }
        flush()
    }

    private fun braceDelta(line: String): Int {
        var delta = 0
        for (c in line) {
            when (c) {
                '{' -> delta++
                '}' -> delta--
            }
        }
        return delta
    }

    private fun isValidFluentId(id: String): Boolean {
        if (id.isEmpty()) return false
        val first = id[0]
        if (first !in 'a'..'z' && first !in 'A'..'Z') return false
        for (i in 1 until id.length) {
            val c = id[i]
            if (c !in 'a'..'z' && c !in 'A'..'Z' && c !in '0'..'9' && c != '-' && c != '_') {
                return false
            }
        }
        return true
    }

    /**
     * Evaluates Fluent `{ $var }` interpolations and nested `{ $var -> [one] ... *[other] ... }`
     * select/plural expressions.
     */
    internal fun formatPattern(
        pattern: String,
        args: Map<String, Any?>,
        localeCode: String,
    ): String {
        val sb = StringBuilder(pattern.length)
        var i = 0
        val len = pattern.length
        while (i < len) {
            val ch = pattern[i]
            if (ch == '{') {
                val close = findMatchingBrace(pattern, i)
                if (close > i) {
                    val inner = pattern.substring(i + 1, close).trim()
                    sb.append(evaluatePlaceable(inner, args, localeCode))
                    i = close + 1
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    private fun evaluatePlaceable(
        expr: String,
        args: Map<String, Any?>,
        localeCode: String,
    ): String {
        if (expr.length >= 2 && expr.startsWith("\"") && expr.endsWith("\"")) {
            return expr.substring(1, expr.length - 1)
        }

        val arrowIdx = findTopLevelArrow(expr)
        if (arrowIdx > 0) {
            val selectorRaw = expr.substring(0, arrowIdx).trim().removePrefix("$").trim()
            val body = expr.substring(arrowIdx + 2)
            val argVal = args[selectorRaw]
            val selected = pickSelectVariant(body, argVal, localeCode)
            return formatPattern(selected, args, localeCode)
        }

        val varName = expr.removePrefix("$").trim()
        val value = args[varName]
        return value?.toString() ?: "{$expr}"
    }

    private fun findTopLevelArrow(expr: String): Int {
        var depth = 0
        for (i in 0 until expr.length - 1) {
            when (expr[i]) {
                '{' -> depth++
                '}' -> depth = (depth - 1).coerceAtLeast(0)
                '-' -> if (depth == 0 && expr[i + 1] == '>') return i
            }
        }
        return -1
    }

    private fun pickSelectVariant(
        body: String,
        selectorValue: Any?,
        localeCode: String,
    ): String {
        val variants = ArrayList<Pair<String, String>>()
        var defaultVariant: String? = null

        var i = 0
        val len = body.length
        while (i < len) {
            // Skip whitespace until `[` or `*[`
            while (i < len && body[i].isWhitespace()) i++
            if (i >= len) break

            val isDefault = body[i] == '*'
            if (isDefault) i++
            if (i >= len || body[i] != '[') {
                i++
                continue
            }
            val keyEnd = body.indexOf(']', i + 1)
            if (keyEnd < 0) break
            val variantKey = body.substring(i + 1, keyEnd).trim()
            val valueStart = keyEnd + 1

            // Scan until next top-level variant marker (`[` or `*[` at brace depth 0 after newline)
            var depth = 0
            var j = valueStart
            while (j < len) {
                val c = body[j]
                if (c == '{') {
                    depth++
                } else if (c == '}') {
                    depth = (depth - 1).coerceAtLeast(0)
                } else if (depth == 0 && c == '\n') {
                    var k = j + 1
                    while (k < len && (body[k] == ' ' || body[k] == '\t')) k++
                    if (k < len && (body[k] == '[' || (body[k] == '*' && k + 1 < len && body[k + 1] == '['))) {
                        break
                    }
                }
                j++
            }

            val variantValue = body.substring(valueStart, j).trim()
            variants.add(variantKey to variantValue)
            if (isDefault) {
                defaultVariant = variantValue
            }
            i = j
        }

        if (variants.isEmpty()) return ""

        val exactStr = selectorValue?.toString()
        if (exactStr != null) {
            variants.firstOrNull { it.first == exactStr }?.let { return it.second }
        }

        val numericVal = when (selectorValue) {
            is Number -> selectorValue.toLong()
            is String -> selectorValue.toLongOrNull()
            else -> null
        }
        if (numericVal != null) {
            if (numericVal == 0L) {
                variants.firstOrNull { it.first == "zero" }?.let { return it.second }
            }
            val category = pluralCategoryFor(localeCode, numericVal)
            variants.firstOrNull { it.first == category }?.let { return it.second }
        }

        return defaultVariant ?: variants.last().second
    }

    private fun pluralCategoryFor(localeCode: String, n: Long): String {
        val absN = kotlin.math.abs(n)
        val lang = localeCode.substringBefore('-').lowercase(Locale.ROOT)
        return when (lang) {
            "id", "ja", "ko", "th", "vi", "zh", "tr" -> "other"
            "fr", "pt", "hi" -> if (absN == 0L || absN == 1L) "one" else "other"
            "he", "iw" -> when (absN) {
                1L -> "one"
                2L -> "two"
                else -> "other"
            }
            "ar" -> when {
                absN == 0L -> "zero"
                absN == 1L -> "one"
                absN == 2L -> "two"
                absN % 100 in 3..10 -> "few"
                absN % 100 in 11..99 -> "many"
                else -> "other"
            }
            "pl" -> {
                val mod10 = absN % 10
                val mod100 = absN % 100
                when {
                    absN == 1L -> "one"
                    mod10 in 2..4 && mod100 !in 12..14 -> "few"
                    else -> "many"
                }
            }
            "ru", "uk" -> {
                val mod10 = absN % 10
                val mod100 = absN % 100
                when {
                    mod10 == 1L && mod100 != 11L -> "one"
                    mod10 in 2..4 && mod100 !in 12..14 -> "few"
                    else -> "many"
                }
            }
            else -> if (absN == 1L) "one" else "other"
        }
    }

    private fun findMatchingBrace(text: String, openIndex: Int): Int {
        var depth = 0
        for (idx in openIndex until text.length) {
            when (text[idx]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return idx
                }
            }
        }
        return -1
    }
}
