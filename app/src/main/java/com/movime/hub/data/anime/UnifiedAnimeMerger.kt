package com.movime.hub.data.anime

import android.util.Base64
import com.movime.hub.model.AnimeCatalogItem
import com.movime.hub.model.AnimeEpisode
import com.movime.hub.model.AnimeEpisodeServer
import com.movime.hub.model.AnimeSeason
import com.movime.hub.model.extractLanguagesArray
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

class UnifiedAnimeMerger(
    private val animeSaltScraper: AnimeSaltScraper,
    private val rareAnimesScraper: RareAnimesScraper,
    private val watchAnimeWorldScraper: WatchAnimeWorldScraper,
    private val hiAnimeScraper: HiAnimeScraper = HiAnimeScraper()
) {
    companion object {
        private const val MERGED_EP_PREFIX = "mergedep://"
        private const val URL_DELIM = "|||"

        private val LANGUAGE_ONLY_LABELS = setOf(
            "hindi", "tamil", "telugu", "kannada", "malayalam", "bengali", "bangla",
            "english", "japanese", "korean", "marathi", "gujarati", "punjabi", "urdu",
            "multi", "multi-audio", "multi audio", "dual audio", "dub", "sub", "auto"
        )

        fun isLanguageOnlyServerLabel(label: String): Boolean {
            val clean = label.trim().lowercase(Locale.US)
            if (clean.isBlank()) return true
            if (clean in LANGUAGE_ONLY_LABELS) return true
            val parts = clean.split(Regex("""[,+/|•\-]+""")).map { it.trim() }.filter { it.isNotBlank() }
            return parts.isNotEmpty() && parts.all { it in LANGUAGE_ONLY_LABELS }
        }

        /**
         * 4-Tier Server Priority Order:
         * 1st: Ravok (100)
         * 2nd: Zephyrix (90)
         * 3rd: RareToons / WatchMultiQuality / WatchNow (75)
         * 4th: HiAnime English DUB (68-70) -> HiAnime Japanese SUB (62-64)
         */
        fun serverPriorityScore(label: String, url: String = "", embedUrl: String = ""): Int {
            val combined = "$label $url $embedUrl".lowercase(Locale.US)
            return when {
                combined.contains("ravok") || combined.contains("as-cdn") || combined.contains("ascdn") -> 100
                combined.contains("zephyrix") || combined.contains("zephyrflick") -> 90
                combined.contains("cybervynx") -> 80
                combined.contains("short.icu") ||
                    combined.contains("abysscdn") ||
                    combined.contains("abyss.") ||
                    combined.contains("hydrax") -> 15
                combined.contains("watchmult") ||
                    combined.contains("rareanimes") ||
                    combined.contains("raretoons") ||
                    combined.contains("animetoonhindi") ||
                    combined.contains("razorshell") ||
                    combined.contains("argon") -> 75
                combined.contains("hianime") && combined.contains("dub") -> when {
                    combined.contains("zokoanime") -> 70
                    combined.contains("hd-1") -> 69
                    else -> 68
                }
                combined.contains("hianime") -> when {
                    combined.contains("zokoanime") -> 64
                    combined.contains("hd-1") -> 63
                    else -> 62
                }
                else -> 50
            }
        }

        fun normalizeUnicodeFractionsAndSpaces(raw: String): String {
            return raw
                .replace("½", " 1/2 ")
                .replace("⅓", " 1/3 ")
                .replace("⅔", " 2/3 ")
                .replace("¼", " 1/4 ")
                .replace("¾", " 3/4 ")
                .replace("⅕", " 1/5 ")
                .replace("⅖", " 2/5 ")
                .replace("⅗", " 3/5 ")
                .replace("⅘", " 4/5 ")
                .replace("⅙", " 1/6 ")
                .replace("⅚", " 5/6 ")
                .replace("⅛", " 1/8 ")
                .replace("⅜", " 3/8 ")
                .replace("⅝", " 5/8 ")
                .replace("⅞", " 7/8 ")
                .replace("’", "'")
                .replace("‘", "'")
                .replace("`", "'")
                // Insert missing space between word and fraction/number e.g. "Ranma1/2" -> "Ranma 1/2"
                .replace(Regex("""([A-Za-z])(\d+/\d+)"""), "$1 $2")
                .replace(Regex("""([A-Za-z]{3,})(\d+)"""), "$1 $2")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        fun normalizeTitleForSearch(rawTitle: String): String {
            val fracFixed = normalizeUnicodeFractionsAndSpaces(rawTitle)
            return stripSeasonAndTags(fracFixed)
                .replace(Regex("""\s*\(\s*(?:19|20)\d{2}\s*\)"""), " ")
                .replace(Regex("""\s+\b(?:19|20)\d{2}\b\s*$"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        fun buildNormalizedSearchVariants(rawQuery: String): List<String> {
            val base = normalizeTitleForSearch(rawQuery)
                .ifBlank { normalizeUnicodeFractionsAndSpaces(rawQuery) }
            if (base.isBlank()) return emptyList()

            val noApostrophe = base.replace("'", "").trim()
            val fractionSpaced = noApostrophe
                .replace(Regex("""(\d+)\s*/\s*(\d+)"""), "$1 $2")
                .replace(Regex("""\s+"""), " ")
                .trim()
            val punctuationSpace = fractionSpaced
                .replace(Regex("""[;:\-–—/]+"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()

            return buildList {
                add(base)
                if (fractionSpaced.isNotBlank()) add(fractionSpaced)
                if (noApostrophe.isNotBlank()) add(noApostrophe)
                if (punctuationSpace.isNotBlank()) add(punctuationSpace)
                val beforeColon = base.substringBefore(":").substringBefore(";").substringBefore(" -").trim()
                if (beforeColon.length >= 3 && !beforeColon.equals(base, ignoreCase = true)) {
                    add(beforeColon.replace("'", "").trim())
                }
                val beforeFraction = base.replace(Regex("""\s*\d+\s*/\s*\d+.*$"""), "").trim()
                if (beforeFraction.length >= 4 && !beforeFraction.equals(base, ignoreCase = true)) {
                    add(beforeFraction)
                }
                val words = punctuationSpace.split(" ").filter { it.isNotBlank() }
                if (words.size >= 3 && words.first().length >= 5) {
                    add(words.first())
                }
                if (punctuationSpace.contains("demons crest", ignoreCase = true)) {
                    add("Devils Crest")
                } else if (punctuationSpace.contains("devils crest", ignoreCase = true)) {
                    add("Demons Crest")
                }
            }
                .map { it.trim() }
                .filter { it.length >= 2 }
                .distinctBy { it.lowercase(Locale.US) }
                .take(4)
        }

        fun stripSeasonAndTags(rawTitle: String): String {
            return normalizeUnicodeFractionsAndSpaces(rawTitle)
                .replace(Regex("\\[[^\\]]*]"), " ")
                // Strip any parenthesized years, language/quality tags, or trailing Japanese Romaji alternate names
                .replace(Regex("\\([^)]*\\)"), " ")
                .replace(
                    Regex(
                        "(?i)\\b(?:full\\s+movie|movie)?\\s*(?:in\\s+)?(?:hindi|tamil|telugu|malayalam|kannada|english|japanese|bengali|bangla|multi[\\s\\-]*audio|dual[\\s\\-]*audio)(?:[\\s,\\-/&+]*(?:hindi|tamil|telugu|malayalam|kannada|english|japanese|bengali|bangla|multi[\\s\\-]*audio|dual[\\s\\-]*audio|dubbed|subbed|dub|sub|episodes?|full\\s+movie|movie|download|watch\\s+online|hd|480p|720p|1080p|bluray|web-dl))*\\b"
                    ),
                    " "
                )
                .replace(
                    Regex(
                        "(?i)\\b(?:season\\s*0*\\d+|\\d+(?:st|nd|rd|th)\\s*season|part\\s*0*\\d+|cour\\s*0*\\d+|complete|all\\s*episodes|episodes?\\s*download|full\\s*movie\\s*download|movie\\s*download|download\\s*hd|watch\\s*online|dubbed|subbed|dual\\s*audio|multi\\s*audio|hd|480p|720p|1080p)\\b"
                    ),
                    " "
                )
                .replace(Regex("""(?i)\s+\bmovie\s*$"""), "")
                .replace(Regex("""^(Watch|Download)\s+""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*[-–:|]?\s*Season\s*\d+.*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+\bS\d{1,2}\b.*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("[:\\-–—|]+\\s*$"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun normalizeSeriesKey(rawTitle: String): String {
            val base = stripSeasonAndTags(rawTitle)
                .lowercase(Locale.US)
                .replace(Regex("""['’`‘]"""), "")
            return base
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        private fun canonicalizeSynonymTokens(key: String): String {
            return key
                .replace(Regex("""\bdevils?\b"""), "demon")
                .replace(Regex("""\bdemons\b"""), "demon")
        }

        private fun computeRawMatchScore(qKey: String, cKey: String): Int {
            if (qKey.isBlank() || cKey.isBlank()) return 0
            if (qKey == cKey) return 100
            val qCompact = qKey.replace(" ", "")
            val cCompact = cKey.replace(" ", "")
            if (qCompact.length >= 4 && qCompact == cCompact) return 98
            if (canonicalizeSynonymTokens(qKey) == canonicalizeSynonymTokens(cKey)) return 96

            val qTokens = qKey.split(" ").filter { it.length >= 2 }
            val cTokens = cKey.split(" ").filter { it.length >= 2 }
            if (qTokens.isEmpty() || cTokens.isEmpty()) return 0

            val qSet = qTokens.toSet()
            val cSet = cTokens.toSet()
            val commonCount = qSet.intersect(cSet).size
            if (commonCount == 0) return 0

            val qCoverage = (commonCount * 100) / qSet.size
            val cCoverage = (commonCount * 100) / cSet.size

            if (qSet.size >= 2 && commonCount < 2) return 0

            if (cKey.startsWith("$qKey ") || qKey.startsWith("$cKey ")) {
                val extraTokens = kotlin.math.abs(cTokens.size - qTokens.size)
                return if (extraTokens <= 2) 90 else 78
            }

            if (qCoverage == 100 && cCoverage >= 65) return 86
            if (qCoverage >= 68 && cCoverage >= 68) return (qCoverage + cCoverage) / 2
            return 0
        }

        fun computeTitleMatchScore(queryTitle: String, candidateTitle: String): Int {
            val qKey = normalizeSeriesKey(queryTitle)
            val cKey = normalizeSeriesKey(candidateTitle)
            val directScore = computeRawMatchScore(qKey, cKey)
            if (directScore == 100) return 100

            val qHead = normalizeSeriesKey(queryTitle.substringBefore("(").substringBefore(":").substringBefore("/"))
            val cHead = normalizeSeriesKey(candidateTitle.substringBefore("(").substringBefore(":").substringBefore("/"))
            val headScore = if (qHead.length >= 3 && cHead.length >= 3) {
                when {
                    qHead == cKey || cHead == qKey || qHead == cHead -> 95
                    else -> computeRawMatchScore(qHead, cHead)
                }
            } else 0

            // Also check inside parentheses in case user searched Japanese Romaji name (e.g. "Tenki no Ko" or "Kimi no Na wa")
            val parenTitle = Regex("""\(([^)]+)\)""").find(candidateTitle)?.groupValues?.getOrNull(1).orEmpty()
            val parenKey = if (parenTitle.isNotBlank()) {
                parenTitle
                    .lowercase(Locale.US)
                    .replace(Regex("""['’`‘]"""), "")
                    .replace(Regex("""[^a-z0-9\s]"""), " ")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
            } else ""
            val parenScore = if (parenKey.length >= 3) computeRawMatchScore(qKey, parenKey) else 0

            return maxOf(directScore, headScore, parenScore)
        }

        fun pickBestMatchingItem(queryTitle: String, candidates: List<AnimeSaltItem>): AnimeSaltItem? {
            var bestItem: AnimeSaltItem? = null
            var bestScore = 0
            for (cand in candidates) {
                val baseScore = computeTitleMatchScore(queryTitle, cand.title)
                if (baseScore < 68) continue
                // Boost AnimeSalt (#1) > WatchAnimeWorld (#2) > RareToons (#3) on ties
                val sourceBonus = when {
                    cand.url.contains("animesalt.", ignoreCase = true) -> 4
                    cand.url.contains("watchanimeworld.", ignoreCase = true) -> 2
                    else -> 0
                }
                val effectiveScore = baseScore + sourceBonus
                if (effectiveScore > bestScore) {
                    bestScore = effectiveScore
                    bestItem = cand
                }
            }
            return bestItem
        }

        fun encodeMergedEpisodeUrl(urls: List<String>): String {
            val distinct = urls.filter { it.isNotBlank() }.distinct()
            if (distinct.size == 1) return distinct.first()
            val payload = distinct.joinToString(URL_DELIM)
            val b64 = Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP or Base64.URL_SAFE)
            return "$MERGED_EP_PREFIX$b64"
        }

        fun decodeMergedEpisodeUrl(url: String): List<String> {
            if (!url.startsWith(MERGED_EP_PREFIX)) return listOf(url)
            return try {
                val b64 = url.removePrefix(MERGED_EP_PREFIX)
                val decoded = String(Base64.decode(b64, Base64.NO_WRAP or Base64.URL_SAFE), Charsets.UTF_8)
                decoded.split(URL_DELIM).filter { it.isNotBlank() }
            } catch (_: Throwable) {
                listOf(url)
            }
        }

        fun mergeItemLists(primary: List<AnimeSaltItem>, secondary: List<AnimeSaltItem>): List<AnimeSaltItem> {
            val map = LinkedHashMap<String, AnimeSaltItem>()

            fun insertOrMerge(item: AnimeSaltItem) {
                val key = normalizeSeriesKey(item.title).ifBlank { item.id }
                val existing = map[key]
                val cleanDisplayTitle = stripSeasonAndTags(item.title).ifBlank { item.title }
                if (existing == null) {
                    map[key] = item.copy(title = cleanDisplayTitle)
                } else {
                    val preferNewAsPrimary = existing.url.contains("rareanimes.", ignoreCase = true) &&
                        item.url.contains("animesalt.", ignoreCase = true)
                    val primaryUrl = if (preferNewAsPrimary) item.url else existing.url
                    val combinedExtras = (listOf(existing.url, item.url) + existing.extraSourceUrls + item.extraSourceUrls)
                        .filter { it.isNotBlank() && it != primaryUrl }
                        .distinct()
                    val bestImg = if (preferNewAsPrimary) {
                        item.imageUrl.ifBlank { existing.imageUrl }
                    } else {
                        existing.imageUrl.ifBlank { item.imageUrl }
                    }
                    val bestYear = existing.year.ifBlank { item.year }
                    val bestType = if (existing.type == "MOVIE" || item.type == "MOVIE" ||
                        primaryUrl.contains("/movies/", ignoreCase = true)
                    ) {
                        "MOVIE"
                    } else {
                        existing.type
                    }
                    val mergedLangs = (existing.availableLanguages + item.availableLanguages).distinct()
                    map[key] = existing.copy(
                        title = existing.title.ifBlank { cleanDisplayTitle },
                        url = primaryUrl,
                        imageUrl = bestImg,
                        type = bestType,
                        year = bestYear,
                        extraSourceUrls = combinedExtras,
                        availableLanguages = mergedLangs
                    )
                }
            }

            primary.forEach { insertOrMerge(it) }
            secondary.forEach { insertOrMerge(it) }
            return map.values.toList()
        }

        fun collectAvailableAudioLanguages(
            servers: List<AnimeSaltServer>
        ): List<String> {
            val found = mutableListOf<String>()
            fun addUnique(lang: String) {
                val clean = lang.trim()
                if (clean.isNotBlank() &&
                    !clean.equals("Unknown", ignoreCase = true) &&
                    !clean.equals("Audio", ignoreCase = true) &&
                    !clean.equals("Multi", ignoreCase = true) &&
                    !clean.equals("Multi-Audio", ignoreCase = true) &&
                    !clean.equals("Multi Audio", ignoreCase = true) &&
                    found.none { it.equals(clean, ignoreCase = true) }
                ) {
                    found.add(clean)
                }
            }

            servers.forEach { srv ->
                if (srv.language.isNotBlank()) {
                    extractLanguagesArray(srv.language).forEach(::addUnique)
                }
                extractLanguagesArray(srv.name).forEach(::addUnique)
            }
            return found
        }
    }

    fun isRareAnimesUrl(url: String): Boolean {
        return rareAnimesScraper.matchesUrl(url)
    }

    fun isWatchAnimeWorldUrl(url: String): Boolean {
        return watchAnimeWorldScraper.matchesUrl(url)
    }

    fun isHiAnimeUrl(url: String): Boolean {
        return hiAnimeScraper.matchesUrl(url)
    }

    private val verifiedOfficialItemCache = java.util.concurrent.ConcurrentHashMap<String, AnimeSaltItem>()
    private val saltTitleMissCache = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val rareTitleMissCache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun isKnownSaltMiss(normKey: String): Boolean {
        if (normKey.isBlank()) return false
        val missedAt = saltTitleMissCache[normKey] ?: return false
        return System.currentTimeMillis() - missedAt < 300_000L
    }

    private fun isKnownRareMiss(normKey: String): Boolean {
        if (normKey.isBlank()) return false
        val missedAt = rareTitleMissCache[normKey] ?: return false
        return System.currentTimeMillis() - missedAt < 300_000L
    }

    suspend fun searchUnified(query: String): List<AnimeSaltItem> = coroutineScope {
        val cleanQuery = stripSeasonAndTags(query).ifBlank { query.trim() }
        val saltDef = async {
            val firstTry = withTimeoutOrNull(6500L) { animeSaltScraper.searchAnime(query) }.orEmpty()
            if (firstTry.isNotEmpty()) {
                firstTry
            } else {
                val retryQuery = if (!cleanQuery.equals(query.trim(), ignoreCase = true)) cleanQuery else query
                withTimeoutOrNull(5000L) { animeSaltScraper.searchAnime(retryQuery) }.orEmpty()
            }
        }
        val watchWorldDef = async {
            withTimeoutOrNull(5500L) { watchAnimeWorldScraper.searchAnime(cleanQuery) }.orEmpty()
        }
        val rareDef = async {
            withTimeoutOrNull(5000L) { rareAnimesScraper.searchAnime(cleanQuery) }.orEmpty()
        }

        // Merge in 1st (AnimeSalt/Ravok) -> 2nd (WatchAnimeWorld/Zephyrix) -> 3rd (RareToons/WatchMultiQuality) order
        val saltItems = saltDef.await()
        val watchItems = watchWorldDef.await()
        val rareItems = rareDef.await()
        val mergedOfficial = mergeItemLists(saltItems, watchItems)
        val mergedAll = mergeItemLists(mergedOfficial, rareItems)
        mergedAll.forEach { item ->
            val key = normalizeSeriesKey(item.title)
            if (key.isNotBlank()) {
                verifiedOfficialItemCache.putIfAbsent(key, item)
            }
        }
        mergedAll
    }

    suspend fun verifyOfficialDubItem(title: String): AnimeSaltItem? = coroutineScope {
        val normKey = normalizeSeriesKey(title)
        if (normKey.isBlank()) return@coroutineScope null
        verifiedOfficialItemCache[normKey]?.let { return@coroutineScope it }

        val found = findBestPlayableByTitle(title)
        if (found != null) {
            verifiedOfficialItemCache[normKey] = found
            return@coroutineScope found
        }
        null
    }

    suspend fun findBestPlayableByTitle(
        title: String,
        altTitles: List<String> = emptyList()
    ): AnimeSaltItem? = coroutineScope {
        val allTitles = (listOf(title) + altTitles)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.US) }
        val normKey = normalizeSeriesKey(title)
        if (normKey.isNotBlank()) {
            verifiedOfficialItemCache[normKey]?.let { cached ->
                return@coroutineScope cached
            }
        }

        val queriesToTry = buildList {
            for (t in allTitles) {
                addAll(buildNormalizedSearchVariants(t))
            }
        }.distinctBy { it.lowercase(Locale.US) }.take(4)

        fun pickAcrossAllTitles(candidates: List<AnimeSaltItem>): AnimeSaltItem? {
            for (t in allTitles) {
                pickBestMatchingItem(t, candidates)?.let { return it }
            }
            return null
        }

        // Run Tier 1 (Ravok / AnimeSalt), Tier 2 (Zephyrix / WatchAnimeWorld), and Tier 3 (RareAnimes)
        // ALL IN PARALLEL with a strict 4-second per-provider timeout so mobile data never stalls sequentially!
        val fastQueries = queriesToTry.take(2)
        if (fastQueries.isNotEmpty()) {
            val saltDef = async {
                if (isKnownSaltMiss(normKey)) {
                    emptyList()
                } else {
                    withTimeoutOrNull(4000L) {
                        fastQueries.map { q ->
                            async { animeSaltScraper.searchAnime(q) }
                        }.awaitAll().flatten()
                    }.orEmpty()
                }
            }
            val watchDef = async {
                withTimeoutOrNull(4000L) {
                    fastQueries.map { q ->
                        async { watchAnimeWorldScraper.searchAnime(q) }
                    }.awaitAll().flatten()
                }.orEmpty()
            }
            val rareDef = async {
                if (isKnownRareMiss(normKey)) {
                    emptyList()
                } else {
                    withTimeoutOrNull(4000L) {
                        fastQueries.map { q ->
                            async { rareAnimesScraper.searchAnime(q) }
                        }.awaitAll().flatten()
                    }.orEmpty()
                }
            }

            val saltItems = saltDef.await()
            val watchItems = watchDef.await()
            val rareItems = rareDef.await()

            val mergedT12 = mergeItemLists(saltItems, watchItems)
            val mergedAll = mergeItemLists(mergedT12, rareItems)
            val matched = pickAcrossAllTitles(mergedAll)
            if (matched != null) {
                if (normKey.isNotBlank()) verifiedOfficialItemCache[normKey] = matched
                return@coroutineScope matched
            }
            if (normKey.isNotBlank() && saltItems.none { cand -> allTitles.any { t -> computeTitleMatchScore(t, cand.title) >= 72 } }) {
                saltTitleMissCache[normKey] = System.currentTimeMillis()
            }
            if (normKey.isNotBlank() && rareItems.none { cand -> allTitles.any { t -> computeTitleMatchScore(t, cand.title) >= 74 } }) {
                rareTitleMissCache[normKey] = System.currentTimeMillis()
            }
        }
        null
    }

    private suspend fun findMatchingSaltDetails(
        animeTitle: String,
        altTitles: List<String> = emptyList()
    ): AnimeSaltDetails? = coroutineScope {
        try {
            val allTitles = (listOf(animeTitle) + altTitles)
                .map { stripSeasonAndTags(it).ifBlank { it.trim() } }
                .filter { it.length >= 2 }
                .distinctBy { it.lowercase(Locale.US) }
            if (allTitles.isEmpty()) return@coroutineScope null
            val cleanQuery = allTitles.first()
            val normKey = normalizeSeriesKey(cleanQuery)
            val cachedItem = if (normKey.isNotBlank()) verifiedOfficialItemCache[normKey] else null
            if (cachedItem != null && animeSaltScraper.matchesUrl(cachedItem.url)) {
                withTimeoutOrNull(5000L) {
                    animeSaltScraper.fetchAnimeDetails(cachedItem.url)
                }?.let { if (it.episodes.isNotEmpty()) return@coroutineScope it }
            }
            if (isKnownSaltMiss(normKey)) {
                return@coroutineScope null
            }

            val queryList = buildList {
                for (t in allTitles) {
                    addAll(buildNormalizedSearchVariants(t))
                }
            }.distinctBy { it.lowercase(Locale.US) }.take(3)

            val allCandidates = queryList.map { q ->
                async {
                    withTimeoutOrNull(2600L) { animeSaltScraper.searchAnime(q) }.orEmpty()
                }
            }.awaitAll().flatten()

            val best = if (allCandidates.isNotEmpty()) {
                allTitles.firstNotNullOfOrNull { t -> pickBestMatchingItem(t, allCandidates) }
                    ?: queryList.firstNotNullOfOrNull { q -> pickBestMatchingItem(q, allCandidates) }
            } else null

            if (best == null) {
                if (normKey.isNotBlank()) {
                    saltTitleMissCache[normKey] = System.currentTimeMillis()
                }
                return@coroutineScope null
            }
            if (normKey.isNotBlank()) verifiedOfficialItemCache.putIfAbsent(normKey, best)
            withTimeoutOrNull(5500L) {
                animeSaltScraper.fetchAnimeDetails(best.url)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun findMatchingRareDetails(
        animeTitle: String,
        altTitles: List<String> = emptyList()
    ): AnimeSaltDetails? = coroutineScope {
        try {
            val allTitles = (listOf(animeTitle) + altTitles)
                .map { stripSeasonAndTags(it).ifBlank { it.trim() } }
                .filter { it.length >= 2 }
                .distinctBy { it.lowercase(Locale.US) }
            if (allTitles.isEmpty()) return@coroutineScope null

            val normKey = normalizeSeriesKey(allTitles.first())
            if (isKnownRareMiss(normKey)) {
                return@coroutineScope null
            }

            val targetKeys = allTitles.map { normalizeSeriesKey(it) }.filter { it.isNotBlank() }.toSet()
            val targetBeforeColons = allTitles
                .map { normalizeSeriesKey(it.substringBefore(":").substringBefore(";")) }
                .filter { it.length >= 5 }
                .toSet()

            val queryList = buildList {
                for (t in allTitles) {
                    addAll(buildNormalizedSearchVariants(t))
                }
            }.distinctBy { it.lowercase(Locale.US) }.take(3)

            val allCandidates = linkedMapOf<String, AnimeSaltItem>()
            queryList.map { q ->
                async {
                    withTimeoutOrNull(2800L) { rareAnimesScraper.searchAnime(q) }.orEmpty()
                }
            }.awaitAll().flatten().forEach { allCandidates.putIfAbsent(it.url, it) }

            val candidates = allCandidates.values.toList()
            if (candidates.isEmpty()) {
                if (normKey.isNotBlank()) rareTitleMissCache[normKey] = System.currentTimeMillis()
                return@coroutineScope null
            }

            var matched = candidates.filter { normalizeSeriesKey(it.title) in targetKeys }
            if (matched.isEmpty() && targetBeforeColons.isNotEmpty()) {
                matched = candidates.filter {
                    normalizeSeriesKey(stripSeasonAndTags(it.title).substringBefore(":")) in targetBeforeColons
                }
            }
            if (matched.isEmpty()) {
                matched = candidates.filter { cand ->
                    allTitles.any { t -> computeTitleMatchScore(t, cand.title) >= 74 }
                }
            }
            if (matched.isEmpty()) {
                if (normKey.isNotBlank()) rareTitleMissCache[normKey] = System.currentTimeMillis()
                return@coroutineScope null
            }

            val primaryMatch = matched.minByOrNull {
                rareAnimesScraper.extractSeasonNumber("${it.title} ${it.url}")
            } ?: return@coroutineScope null

            val extraSeasons = linkedMapOf<Int, String>()
            for (m in matched) {
                val sNum = rareAnimesScraper.extractSeasonNumber("${m.title} ${m.url}")
                extraSeasons.putIfAbsent(sNum, m.url)
            }

            withTimeoutOrNull(5500L) {
                rareAnimesScraper.fetchAnimeDetails(primaryMatch.url, extraSeasons)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun mergePrimaryAndSecondaryDetails(
        primary: AnimeSaltDetails,
        secondary: AnimeSaltDetails?
    ): AnimeSaltDetails {
        if (secondary == null || secondary.episodes.isEmpty()) {
            return primary.copy(
                title = stripSeasonAndTags(primary.title).ifBlank { primary.title }
            )
        }
        if (primary.episodes.isEmpty()) {
            return secondary.copy(
                title = stripSeasonAndTags(secondary.title).ifBlank { secondary.title }
            )
        }

        val allSeasonNums = (primary.availableSeasons + secondary.availableSeasons +
            primary.episodes.map { it.seasonNumber.coerceAtLeast(1) } +
            secondary.episodes.map { it.seasonNumber.coerceAtLeast(1) })
            .distinct()
            .sorted()

        val mergedEpisodes = mutableListOf<AnimeSaltEpisode>()
        for (sNum in allSeasonNums) {
            val pEps = primary.episodes
                .filter { it.seasonNumber.coerceAtLeast(1) == sNum }
                .associateBy { it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1 }
            val sEps = secondary.episodes
                .filter { it.seasonNumber.coerceAtLeast(1) == sNum }
                .associateBy { it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1 }
            val epNums = (pEps.keys + sEps.keys).distinct().sorted()
            for (epNum in epNums) {
                val p = pEps[epNum]
                val s = sEps[epNum]
                when {
                    p != null && s != null -> {
                        val combinedUrls = (decodeMergedEpisodeUrl(p.url) + decodeMergedEpisodeUrl(s.url))
                            .filter { it.isNotBlank() }
                            .distinct()
                        mergedEpisodes.add(
                            p.copy(
                                url = encodeMergedEpisodeUrl(combinedUrls),
                                title = p.title.ifBlank { s.title }
                            )
                        )
                    }
                    p != null -> mergedEpisodes.add(p)
                    s != null -> mergedEpisodes.add(s)
                }
            }
        }

        val combinedExtras = (listOf(primary.seriesUrl, secondary.seriesUrl) +
            primary.extraSourceUrls + secondary.extraSourceUrls)
            .filter { it.isNotBlank() && it != primary.seriesUrl }
            .distinct()

        return primary.copy(
            title = stripSeasonAndTags(primary.title).ifBlank { primary.title },
            imageUrl = primary.imageUrl.ifBlank { secondary.imageUrl },
            synopsis = primary.synopsis.ifBlank { secondary.synopsis },
            languages = (primary.languages + secondary.languages).distinct(),
            episodes = if (mergedEpisodes.isNotEmpty()) mergedEpisodes else primary.episodes,
            availableSeasons = allSeasonNums,
            extraSourceUrls = combinedExtras
        )
    }

    suspend fun fetchUnifiedDetails(
        primaryUrl: String,
        extraUrls: List<String> = emptyList(),
        fallbackTitle: String = "",
        altTitles: List<String> = emptyList(),
        anilistId: Int = 0,
        malId: Int = 0,
        episodeCount: Int = 0,
        isMovieHint: Boolean = false
    ): AnimeSaltDetails? = coroutineScope {
        val allCandidateUrls = (listOf(primaryUrl) + extraUrls)
            .filter { it.isNotBlank() && !isHiAnimeUrl(it) }
            .distinct()

        val saltCandidateUrls = allCandidateUrls.filter { animeSaltScraper.matchesUrl(it) }
        val watchCandidateUrls = allCandidateUrls.filter { isWatchAnimeWorldUrl(it) }
        val rareCandidateUrls = allCandidateUrls.filter { isRareAnimesUrl(it) }

        // Run Tier 1 (Ravok / AnimeSalt), Tier 2 (Zephyrix / WatchAnimeWorld), and Tier 3 (RareAnimes)
        // ALL IN PARALLEL with a 4-second per-provider timeout so mobile data returns fast!
        val saltDetailsDef = async {
            withTimeoutOrNull(4000L) {
                val directSalt = if (saltCandidateUrls.isNotEmpty()) {
                    saltCandidateUrls.map { u ->
                        async { animeSaltScraper.fetchAnimeDetails(u) }
                    }.awaitAll().filterNotNull().firstOrNull { it.episodes.isNotEmpty() }
                } else {
                    null
                }
                directSalt ?: if (fallbackTitle.isNotBlank()) {
                    findMatchingSaltDetails(fallbackTitle, altTitles)
                } else {
                    null
                }
            }
        }

        val watchDetailsDef = async {
            withTimeoutOrNull(4000L) {
                val directWatch = if (watchCandidateUrls.isNotEmpty()) {
                    watchCandidateUrls.map { u ->
                        async { watchAnimeWorldScraper.fetchAnimeDetails(u) }
                    }.awaitAll().filterNotNull().firstOrNull { it.episodes.isNotEmpty() }
                } else {
                    null
                }
                directWatch ?: if (fallbackTitle.isNotBlank()) {
                    watchAnimeWorldScraper.fetchAnimeDetailsByTitle(
                        animeTitle = fallbackTitle,
                        altTitles = altTitles,
                        isMovieHint = isMovieHint
                    )
                } else {
                    null
                }
            }
        }

        val rareDetailsDef = async {
            withTimeoutOrNull(4000L) {
                val directRare = if (rareCandidateUrls.isNotEmpty()) {
                    rareCandidateUrls.map { u ->
                        async { rareAnimesScraper.fetchAnimeDetails(u) }
                    }.awaitAll().filterNotNull().firstOrNull { it.episodes.isNotEmpty() }
                } else {
                    null
                }
                directRare ?: if (fallbackTitle.isNotBlank()) {
                    findMatchingRareDetails(fallbackTitle, altTitles)
                } else {
                    null
                }
            }
        }

        val saltDetails = saltDetailsDef.await()
        val watchDetails = watchDetailsDef.await()
        val rareDetails = rareDetailsDef.await()

        // Strictly merge primary Hindi/Multi-Audio providers (Tier 1 > Tier 2 > Tier 3) and NEVER invoke HiAnime if any succeeded!
        val primaryFound = listOfNotNull(
            saltDetails?.takeIf { it.episodes.isNotEmpty() },
            watchDetails?.takeIf { it.episodes.isNotEmpty() },
            rareDetails?.takeIf { it.episodes.isNotEmpty() }
        )
        if (primaryFound.isNotEmpty()) {
            var merged = primaryFound.first()
            for (extra in primaryFound.drop(1)) {
                merged = mergePrimaryAndSecondaryDetails(merged, extra)
            }
            return@coroutineScope merged
        }

        // Tier 4 Fallback: ONLY invoke HiAnime / ZokoAnime when ALL primary Hindi/multi-audio providers returned 0 episodes!
        if (fallbackTitle.isNotBlank() || anilistId > 0 || malId > 0) {
            val hiAnimeDetails = withTimeoutOrNull(6000L) {
                hiAnimeScraper.fetchAnimeDetailsByTitle(
                    animeTitle = fallbackTitle,
                    altTitles = altTitles,
                    anilistId = anilistId,
                    malId = malId,
                    episodeCount = episodeCount,
                    isMovieHint = isMovieHint
                )
            }
            if (hiAnimeDetails != null && hiAnimeDetails.episodes.isNotEmpty()) {
                return@coroutineScope hiAnimeDetails
            }
        }

        null
    }

    suspend fun fetchLazySeasonEpisodes(
        season: AnimeSeason,
        fallbackTitle: String = ""
    ): List<AnimeEpisode> = coroutineScope {
        val existing = season.episodes
        val isCompleteExisting = !existing.isNullOrEmpty() &&
            (existing.size > 1 || existing.first().epNum == 1)
        if (isCompleteExisting) return@coroutineScope existing.orEmpty()
        val allUrls = season.allPostUrls
        val saltUrl = allUrls.firstOrNull { animeSaltScraper.matchesUrl(it) }
            ?: if (fallbackTitle.isNotBlank()) findMatchingSaltDetails(fallbackTitle)?.seriesUrl else null

        if (!saltUrl.isNullOrBlank()) {
            val loadedSaltEps = withTimeoutOrNull(6500L) {
                animeSaltScraper.fetchSeasonEpisodesOnDemand(saltUrl, season.seasonNum)
            }.orEmpty()
            if (loadedSaltEps.isNotEmpty()) {
                return@coroutineScope loadedSaltEps
                    .sortedBy { it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1 }
                    .mapIndexed { idx, ep ->
                        val epNum = ep.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: (idx + 1)
                        AnimeEpisode(
                            epNum = epNum,
                            title = ep.title.ifBlank { "Episode $epNum" },
                            servers = listOf(
                                AnimeEpisodeServer(
                                    label = "Auto",
                                    url = ep.url,
                                    sourceName = AnimeSaltScraper.SOURCE_NAME
                                )
                            )
                        )
                    }
            }
        }

        val candidateUrl = allUrls.firstOrNull().orEmpty()
        val details = fetchUnifiedDetails(
            primaryUrl = candidateUrl,
            extraUrls = allUrls.drop(1),
            fallbackTitle = fallbackTitle
        ) ?: return@coroutineScope emptyList()
        val map = toSeasonsMap(details)
        map[season.seasonNum]?.episodes ?: map.values.firstOrNull()?.episodes.orEmpty()
    }

    private fun cleanAndSortServers(rawServers: List<AnimeSaltServer>): List<AnimeSaltServer> {
        return rawServers
            .filter { srv ->
                val isRare = srv.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true) ||
                    AnimeStreamResolver.isRareServerUrl(srv.embedUrl)
                srv.embedUrl.isNotBlank() &&
                    !AnimeStreamResolver.isBlockedLandingPageUrl(srv.embedUrl) &&
                    (isRare || !AnimeStreamResolver.isNonStreamableFileHost(srv.embedUrl)) &&
                    (isRare || !AnimeStreamResolver.isDownloadOrVerificationLabel(srv.name))
            }
            .distinctBy { "${it.name.trim().lowercase(Locale.US)}|${it.embedUrl.trimEnd('/')}" }
            .distinctBy { it.embedUrl.trimEnd('/') }
            .sortedByDescending { srv -> serverPriorityScore(srv.name, srv.embedUrl) }
    }

    /**
     * On-demand Tier 2 escalation (#2 Zephyrix / WatchAnimeWorld):
     * Invoked when Tier 1 (Ravok) fails to resolve a playable stream or has no servers.
     */
    suspend fun fetchTier2ZephyrixServers(
        animeTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean,
        altTitles: List<String> = emptyList()
    ): List<AnimeSaltServer> = coroutineScope {
        val candidateTitles = (listOf(animeTitle) + altTitles)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.US) }
            .take(3)
        if (candidateTitles.isEmpty()) return@coroutineScope emptyList()
        var raw: List<AnimeSaltServer> = emptyList()
        for (titleVariant in candidateTitles) {
            raw = withTimeoutOrNull(6000L) {
                watchAnimeWorldScraper.fetchServersForEpisode(
                    animeTitle = titleVariant,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    isMovie = isMovie
                )
            }.orEmpty()
            if (raw.isNotEmpty()) break
        }
        cleanAndSortServers(
            raw.filter { srv ->
                !AnimeStreamResolver.isNonStreamableFileHost(srv.embedUrl)
            }
        )
    }

    /**
     * On-demand Tier 3 escalation (#3 RareToons / WatchMultiQuality / WatchNow):
     * Invoked when both Tier 1 (Ravok) and Tier 2 (Zephyrix) fail to resolve a playable stream.
     */
    suspend fun fetchTier3RareServers(
        episodeUrl: String,
        animeTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean,
        altTitles: List<String> = emptyList()
    ): List<AnimeSaltServer> = coroutineScope {
        val urls = decodeMergedEpisodeUrl(episodeUrl).filter { isRareAnimesUrl(it) }
        val accumulated = mutableListOf<AnimeSaltServer>()
        if (urls.isNotEmpty()) {
            val bundles = urls.map { u ->
                async {
                    withTimeoutOrNull(6500L) { rareAnimesScraper.fetchEpisodeMedia(u) }
                        ?: EpisodeMediaBundle(emptyList(), emptyList())
                }
            }.awaitAll()
            bundles.forEach { accumulated.addAll(it.servers) }
        } else if (animeTitle.isNotBlank()) {
            val rareBundle = withTimeoutOrNull(6500L) {
                val rareDetails = findMatchingRareDetails(animeTitle, altTitles)
                val matchedEp = rareDetails?.episodes?.firstOrNull {
                    val epNum = it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1
                    (it.seasonNumber == seasonNumber && epNum == episodeNumber) || isMovie
                } ?: if (isMovie) rareDetails?.episodes?.firstOrNull() else null
                if (matchedEp != null && matchedEp.url.isNotBlank()) {
                    rareAnimesScraper.fetchEpisodeMedia(matchedEp.url)
                } else {
                    EpisodeMediaBundle(emptyList(), emptyList())
                }
            } ?: EpisodeMediaBundle(emptyList(), emptyList())
            accumulated.addAll(rareBundle.servers)
        }
        cleanAndSortServers(accumulated)
    }

    suspend fun fetchEpisodeServers(
        episodeUrl: String,
        animeTitle: String = "",
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
        isMovie: Boolean = false,
        altTitles: List<String> = emptyList(),
        anilistId: Int = 0,
        malId: Int = 0
    ): EpisodeMediaBundle = coroutineScope {
        val urls = decodeMergedEpisodeUrl(episodeUrl)
            .filter { it.isNotBlank() }

        // If episode is already a HiAnime / ZokoAnime virtual URL, resolve directly from HiAnime (DUB first, then SUB)
        val hiAnimeUrls = urls.filter { isHiAnimeUrl(it) }
        if (hiAnimeUrls.isNotEmpty()) {
            val hiAnimeServers = withTimeoutOrNull(7500L) {
                hiAnimeScraper.fetchServersForEpisode(
                    episodeUrl = hiAnimeUrls.first(),
                    animeTitle = animeTitle,
                    altTitles = altTitles,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    anilistId = anilistId,
                    malId = malId,
                    isMovieHint = isMovie
                )
            }.orEmpty()
            return@coroutineScope EpisodeMediaBundle(
                servers = cleanAndSortServers(hiAnimeServers),
                downloads = emptyList()
            )
        }

        val saltUrls = urls.filter { animeSaltScraper.matchesUrl(it) }
        val watchUrls = urls.filter { isWatchAnimeWorldUrl(it) }
        val directRareUrls = urls.filter { isRareAnimesUrl(it) }

        // Run Tier 1 (Ravok / AnimeSalt), Tier 2 (Zephyrix / WatchAnimeWorld), and Tier 3 (RareAnimes)
        // IN PARALLEL with a strict 4-second per-provider timeout!
        val saltDef = async {
            withTimeoutOrNull(4000L) {
                if (saltUrls.isNotEmpty()) {
                    saltUrls.map { u ->
                        async { animeSaltScraper.fetchEpisodeMedia(u) }
                    }.awaitAll().flatMap { it.servers }
                } else if (animeTitle.isNotBlank() && !isKnownSaltMiss(normalizeSeriesKey(animeTitle))) {
                    val saltDetails = findMatchingSaltDetails(animeTitle, altTitles)
                    if (saltDetails != null) {
                        val seasonEps = saltDetails.episodes.filter { it.seasonNumber == seasonNumber }.ifEmpty {
                            if (saltDetails.seriesUrl.isNotBlank() && seasonNumber > 1) {
                                animeSaltScraper.fetchSeasonEpisodesOnDemand(saltDetails.seriesUrl, seasonNumber)
                            } else {
                                emptyList()
                            }
                        }
                        val pool = seasonEps.ifEmpty { saltDetails.episodes }
                        val matchedEp = pool.firstOrNull {
                            val epNum = it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1
                            (it.seasonNumber == seasonNumber && epNum == episodeNumber) || isMovie
                        } ?: pool.firstOrNull()
                        if (matchedEp != null && matchedEp.url.isNotBlank()) {
                            animeSaltScraper.fetchEpisodeMedia(matchedEp.url).servers
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                } else {
                    emptyList()
                }
            }.orEmpty()
        }

        val watchWorldDef = async {
            withTimeoutOrNull(4000L) {
                val directWatchServers = if (watchUrls.isNotEmpty()) {
                    watchUrls.map { u ->
                        async { watchAnimeWorldScraper.fetchServersFromEpisodeUrl(u) }
                    }.awaitAll().flatten()
                } else {
                    emptyList()
                }
                if (directWatchServers.isNotEmpty()) {
                    directWatchServers
                } else {
                    fetchTier2ZephyrixServers(
                        animeTitle = animeTitle,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        isMovie = isMovie,
                        altTitles = altTitles
                    )
                }
            }.orEmpty()
        }

        val rareDef = async {
            withTimeoutOrNull(4000L) {
                if (directRareUrls.isNotEmpty()) {
                    directRareUrls.map { u ->
                        async { rareAnimesScraper.fetchEpisodeMedia(u) }
                    }.awaitAll().flatMap { it.servers }
                } else {
                    fetchTier3RareServers(
                        episodeUrl = episodeUrl,
                        animeTitle = animeTitle,
                        seasonNumber = seasonNumber,
                        episodeNumber = episodeNumber,
                        isMovie = isMovie,
                        altTitles = altTitles
                    )
                }
            }.orEmpty()
        }

        val accumulatedServers = mutableListOf<AnimeSaltServer>()
        accumulatedServers.addAll(saltDef.await())
        accumulatedServers.addAll(watchWorldDef.await())
        accumulatedServers.addAll(rareDef.await())

        var cleaned = cleanAndSortServers(accumulatedServers)

        // Strictly enforce Tier 4 fallback: ONLY invoke HiAnime when ALL primary Hindi/Multi-Audio providers return 0 servers!
        if (cleaned.isEmpty() && (animeTitle.isNotBlank() || anilistId > 0 || malId > 0)) {
            val hiAnimeServers = withTimeoutOrNull(7500L) {
                hiAnimeScraper.fetchServersForEpisode(
                    episodeUrl = "",
                    animeTitle = animeTitle,
                    altTitles = altTitles,
                    seasonNumber = seasonNumber,
                    episodeNumber = episodeNumber,
                    anilistId = anilistId,
                    malId = malId,
                    isMovieHint = isMovie
                )
            }.orEmpty()
            accumulatedServers.addAll(hiAnimeServers)
            cleaned = cleanAndSortServers(accumulatedServers)
        }

        EpisodeMediaBundle(
            servers = cleaned,
            downloads = emptyList()
        )
    }

    fun toCatalogItem(item: AnimeSaltItem, defaultRatio: String = "2:3", defaultFocusX: Int = 50): AnimeCatalogItem {
        val isMov = item.type.equals("MOVIE", ignoreCase = true) ||
            item.url.contains("/movies/", ignoreCase = true) ||
            com.movime.hub.model.isMovieEntry(item.title, item.url, null)
        return AnimeCatalogItem(
            rawTitle = item.title,
            url = item.url,
            sitePoster = item.imageUrl,
            aspectRatio = defaultRatio,
            focusX = defaultFocusX,
            sourceName = when {
                isHiAnimeUrl(item.url) -> HiAnimeScraper.SOURCE_NAME
                isWatchAnimeWorldUrl(item.url) -> WatchAnimeWorldScraper.SOURCE_NAME
                isRareAnimesUrl(item.url) -> RareAnimesScraper.SOURCE_NAME
                else -> AnimeSaltScraper.SOURCE_NAME
            },
            extraSourceUrls = item.extraSourceUrls,
            availableLanguages = item.availableLanguages,
            isMovieHint = isMov
        )
    }

    fun toSeasonsMap(details: AnimeSaltDetails): Map<Int, AnimeSeason> {
        val grouped = details.episodes.groupBy { it.seasonNumber.coerceAtLeast(1) }
        val allSeasonNums = (details.availableSeasons + grouped.keys)
            .map { it.coerceAtLeast(1) }
            .distinct()
            .sorted()

        val primarySeriesUrl = details.seriesUrl.ifBlank { details.id }
        val result = LinkedHashMap<Int, AnimeSeason>()

        for (seasonNum in allSeasonNums) {
            val rawEps = grouped[seasonNum].orEmpty()
            val isMovieBoxEps = rawEps.any {
                it.url.startsWith("js://", ignoreCase = true) ||
                    it.url.startsWith("moviebox://", ignoreCase = true)
            }
            val hasCompleteSeasonEps = isMovieBoxEps ||
                rawEps.size > 1 ||
                (rawEps.size == 1 && (
                    details.availableSeasons.size <= 1 ||
                        (rawEps.first().number.filter { it.isDigit() }.toIntOrNull() ?: 1) == 1
                    ))
            if (rawEps.isNotEmpty() && hasCompleteSeasonEps) {
                val eps = rawEps
                    .sortedBy { it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1 }
                    .mapIndexed { idx, ep ->
                        val epNum = ep.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: (idx + 1)
                        AnimeEpisode(
                            epNum = epNum,
                            title = ep.title.ifBlank { "Episode $epNum" },
                            servers = listOf(
                                AnimeEpisodeServer(
                                    label = "Auto",
                                    url = ep.url,
                                    sourceName = when {
                                        isHiAnimeUrl(ep.url) -> HiAnimeScraper.SOURCE_NAME
                                        isWatchAnimeWorldUrl(ep.url) -> WatchAnimeWorldScraper.SOURCE_NAME
                                        isRareAnimesUrl(ep.url) -> RareAnimesScraper.SOURCE_NAME
                                        else -> AnimeSaltScraper.SOURCE_NAME
                                    }
                                )
                            )
                        )
                    }
                result[seasonNum] = AnimeSeason(
                    seasonNum = seasonNum,
                    label = "Season $seasonNum",
                    episodes = eps,
                    postUrl = primarySeriesUrl,
                    sourcePostUrls = details.extraSourceUrls
                )
            } else {
                // Lazy-loaded season (or incomplete single stray link): fetched on-demand when selected in dropdown
                result[seasonNum] = AnimeSeason(
                    seasonNum = seasonNum,
                    label = "Season $seasonNum",
                    episodes = null,
                    postUrl = primarySeriesUrl,
                    sourcePostUrls = details.extraSourceUrls
                )
            }
        }
        return result
    }
}