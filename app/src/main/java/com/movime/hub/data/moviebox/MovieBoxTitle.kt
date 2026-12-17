package com.movime.hub.data.moviebox

import java.util.Locale

/**
 * Title normalization and language code mapping ported from MovieBox-Tui (`title.rs`).
 */
object MovieBoxTitle {

    private val LANGUAGE_SUFFIX_TAGS = listOf(
        "hindi", "tamil", "telugu", "kannada", "malayalam", "bengali",
        "marathi", "punjabi", "gujarati", "urdu", "english", "spanish",
        "french", "german", "italian", "japanese", "korean", "chinese",
        "russian", "portuguese", "turkish", "arabic", "dub", "audio",
        "multi", "season"
    )

    fun cleanMovieBoxTitle(rawTitle: String): String {
        var title = rawTitle.trim()
        if (title.isEmpty()) return ""

        while (title.startsWith('[')) {
            val closePos = title.indexOf(']')
            if (closePos >= 0) {
                val remainder = title.substring(closePos + 1).trim()
                if (remainder.isNotEmpty()) {
                    title = remainder
                } else {
                    break
                }
            } else {
                break
            }
        }

        val openBracket = title.indexOf('[')
        if (openBracket > 0) {
            title = title.substring(0, openBracket).trim()
        }

        val openParen = title.indexOf('(')
        if (openParen > 0) {
            val inside = title.substring(openParen + 1)
            val insideContent = inside.substringBefore(')').trim()
            val yearNum = if (insideContent.length == 4 && insideContent.all { it.isDigit() }) {
                insideContent.toIntOrNull()
            } else {
                null
            }
            val isYear = yearNum != null && yearNum in 1900..2099
            if (!isYear) {
                title = title.substring(0, openParen).trim()
            }
        }

        val dashPos = title.lastIndexOf(" - ")
        if (dashPos >= 0) {
            val suffix = title.substring(dashPos + 3)
            val lowerSuffix = suffix.lowercase(Locale.US)
            val isTag = LANGUAGE_SUFFIX_TAGS.any { lowerSuffix.contains(it) } ||
                (suffix.firstOrNull()?.let { it == 's' || it == 'S' } == true &&
                    suffix.substring(1).all { it.isDigit() || it == '-' })
            if (isTag) {
                title = title.substring(0, dashPos).trim()
            }
        }

        val sIdx = title.lastIndexOf(" S")
        if (sIdx >= 0) {
            val suffix = title.substring(sIdx + 2)
            val isSeason = suffix.firstOrNull()?.isDigit() == true &&
                suffix.all { it.isDigit() || it == '-' || it == 'S' }
            if (isSeason) {
                title = title.substring(0, sIdx).trim()
            }
        }

        val seasonIdx = title.lowercase(Locale.US).lastIndexOf(" season ")
        if (seasonIdx >= 0) {
            title = title.substring(0, seasonIdx).trim()
        }

        for (sep in charArrayOf('_', ' ', '.', '-')) {
            val sepPos = title.lastIndexOf(sep)
            if (sepPos >= 0) {
                val suffix = title.substring(sepPos + 1)
                val isRes = (suffix.endsWith('p') || suffix.endsWith('P')) &&
                    suffix.length > 1 &&
                    suffix.dropLast(1).all { it.isDigit() } &&
                    (suffix.dropLast(1).toIntOrNull()?.let { it in 144..8640 } == true)
                if (isRes) {
                    title = title.substring(0, sepPos).trim()
                }
            }
        }

        val cleaned = title.trimEnd('-', ':', '_', '.', ' ').trim()
        return cleaned.ifEmpty { rawTitle.trim() }
    }

    fun languageToCode(name: String): String? {
        return when (name.trim().lowercase(Locale.US)) {
            "english", "en", "eng" -> "en"
            "spanish", "es", "spa", "español", "castellano" -> "es"
            "hindi", "hi", "hin" -> "hi"
            "french", "fr", "fre", "fra", "français" -> "fr"
            "german", "de", "ger", "deu", "deutsch" -> "de"
            "italian", "it", "ita", "italiano" -> "it"
            "japanese", "ja", "jpn", "日本語" -> "ja"
            "korean", "ko", "kor", "한국어" -> "ko"
            "chinese", "zh", "zho", "chi", "中文", "mandarin", "cantonese" -> "zh"
            "portuguese", "pt", "por", "português" -> "pt"
            "russian", "ru", "rus", "русский" -> "ru"
            "arabic", "ar", "ara", "العربية" -> "ar"
            "turkish", "tr", "tur", "türkçe" -> "tr"
            "bengali", "bn", "ben", "বাংলা" -> "bn"
            "tamil", "ta", "tam", "தமிழ்" -> "ta"
            "telugu", "te", "tel", "తెలుగు" -> "te"
            "malayalam", "ml", "mal", "മലയാളം" -> "ml"
            "kannada", "kn", "kan", "ಕನ್ನಡ" -> "kn"
            "marathi", "mr", "mar", "मराठी" -> "mr"
            "punjabi", "pa", "pan", "ਪੰਜਾਬੀ" -> "pa"
            "gujarati", "gu", "guj", "ગુજરાતી" -> "gu"
            "urdu", "ur", "urd", "اردو" -> "ur"
            "indonesian", "id", "ind", "bahasa" -> "id"
            "thai", "th", "tha", "ไทย" -> "th"
            "vietnamese", "vi", "vie", "tiếng việt" -> "vi"
            "dutch", "nl", "dut", "nld", "nederlands" -> "nl"
            "polish", "pl", "pol", "polski" -> "pl"
            "swedish", "sv", "swe", "svenska" -> "sv"
            "danish", "da", "dan", "dansk" -> "da"
            "norwegian", "no", "nor", "norsk" -> "no"
            "finnish", "fi", "fin", "suomi" -> "fi"
            "greek", "el", "ell", "gre", "ελληνικά" -> "el"
            "hebrew", "he", "heb", "עברית" -> "he"
            "czech", "cs", "cze", "ces", "čeština" -> "cs"
            "hungarian", "hu", "hun", "magyar" -> "hu"
            "romanian", "ro", "rum", "ron", "română" -> "ro"
            "ukrainian", "uk", "ukr", "українська" -> "uk"
            "persian", "fa", "fas", "per", "فارسی" -> "fa"
            "tagalog", "tl", "fil", "filipino" -> "tl"
            "malay", "ms", "msa", "may", "melayu" -> "ms"
            else -> null
        }
    }
}
