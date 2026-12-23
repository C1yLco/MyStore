package com.looker.droidify.external

/**
 * One app among several published by a single repository. Told apart either by what its tags carry
 * around the version number, when each release belongs to one app (ente-io/ente's "auth-v4.4.25" next
 * to "photos-v1.2.3", bitwarden/android's "v2026.9.1-bwa" next to "v2026.9.1-bwpm"), or by the name of
 * its APK, when every release carries several apps at once (nullcpy/rvb's
 * "meesho-debakarr-v29.6-arm64-v8a.apk" next to "discord-venus-v348.10-Stable-arm64-v8a.apk").
 */
data class ReleaseFamily(
    /** Readable name: the tag's marker or the APK's name prettified ("Auth", "Photos Desktop",
     *  "Meesho Debakarr"), or the repository's own name for the family whose tags carry no marker. */
    val name: String,
    /** The keyword pinning a source to this family through [ExternalApp.versionIncludeFilter] ("auth-v",
     *  "-bwa"). Null for the unmarked family, which can only be reached by excluding the others, and for
     *  a family told apart by its APK name. */
    val keyword: String?,
    /** The family's newest release, shown so the user can recognise the app by its tag and APK. */
    val latest: Release,
    /** The [ExternalApp.apkFilter] pinning a source to this family, for one told apart by its APK name
     *  ("^meesho-debakarr[-_]v?\d"). Null for a family told apart by its tags. */
    val apkFilter: String? = null,
    /** Stable even when the picker has a localized display name. */
    val variant: String = variantOf(name),
)

/**
 * The apps [releases] (newest first) belong to: told apart by their tags when those name more than one
 * ([releaseFamilies]), else by their APK names ([apkFamilies]). A single family, or none, back means a
 * regular, single-app repository.
 */
fun appFamilies(releases: List<Release>, unmarkedName: String): List<ReleaseFamily> =
    if (releases.any { release -> release.assets.any { apkChannel(it.name) == "nonroot-embedded" } }) {
        // A qualifier like v2.3.5.step2 is not an app when the release ships multiple embedded APKs.
        apkFamilies(releases).ifEmpty { releaseFamilies(releases, unmarkedName) }
    } else {
        releaseFamilies(releases, unmarkedName).takeIf { it.size > 1 } ?: apkFamilies(releases)
    }

// Before the APK has supplied a label, use aliases only in the project defining those names.
internal fun ExternalApp.familyAlias(key: String): String? {
    if (!effectiveHost.equals("github.com", true) || !path.equals("ldxm666/MapAdKiller", true)) return null
    return when (key.removeSuffix("-nonroot-embedded").removeSuffix("-official")) {
        "amap" -> "高德地图"
        "baidu" -> "百度地图"
        "tencent" -> "腾讯地图"
        "mapadkiller-lsp" -> "MapAdKiller"
        else -> null
    }
}

/**
 * Groups [releases] (newest first) by the app they belong to, in order of each app's newest release.
 * A release whose tag carries no version number is left out: a moving tag such as "nightly" says
 * nothing about which app it is. A single family back means a regular, single-app repository.
 */
fun releaseFamilies(releases: List<Release>, unmarkedName: String): List<ReleaseFamily> {
    val families = LinkedHashMap<String?, ReleaseFamily>()
    for (release in releases) {
        val marker = if (release.isMegurineCodename()) UNMARKED else tagMarker(release.tag) ?: continue
        val key = marker.keyword?.lowercase()
        if (key in families) continue
        families[key] = ReleaseFamily(
            name = marker.name?.let(::prettifyRepoName) ?: unmarkedName,
            keyword = marker.keyword,
            latest = release,
        )
    }
    return families.values.toList()
}

/**
 * Groups the APKs of [releases] (newest first) by the app they are, for a repository whose every release
 * carries several apps side by side. An APK is known by the text before its version number, minus any
 * architecture, build-type or store-flavour word, or build number ("meesho-debakarr-v29.6-arm64-v8a.apk"
 * is "meesho-debakarr", "MyApp-fdroid-1.2.apk" is "MyApp", "net.gsantner.markor-v164-2.16.1.apk" is
 * "net.gsantner.markor"), so the builds of one app stay one app. An APK whose name carries no version is
 * left out: "app-release.apk" says nothing about which app it is.
 *
 * Empty unless at least one release carries two different apps at once: a project that renamed its APK
 * at some point has two names across its history, never side by side, and is still a single app.
 */
fun apkFamilies(releases: List<Release>): List<ReleaseFamily> {
    class Found(val stem: String, val channel: String?, val latest: Release, val extraWords: MutableSet<String>) {
        var buildNumber = false
    }
    val found = LinkedHashMap<String, Found>()
    var sideBySide = false
    for (release in releases) {
        val names = release.assets
            .filter { it.name.endsWith(".apk", ignoreCase = true) }
            .mapNotNull { asset -> apkName(asset.name)?.let { it to apkChannel(asset.name) } }
        if (names.distinctBy { (name, channel) -> name.stem.lowercase() to channel }.size > 1) sideBySide = true
        for ((name, channel) in names) {
            val key = name.stem.lowercase() + ":" + channel.orEmpty()
            val family = found.getOrPut(key) { Found(name.stem, channel, release, mutableSetOf()) }
            family.extraWords += name.extraWords
            family.buildNumber = family.buildNumber || name.hasBuildNumber
        }
    }
    if (!sideBySide || found.size < 2) return emptyList()
    return found.values.map {
        // The words seen between the name and the version are allowed there, and nothing else: so
        // "instagram-hushgram" doesn't also take "instagram-hushgram-clone-v451.apk". A build number
        // seen there is allowed as any, since the next build carries the next one.
        val allowed = it.extraWords.sorted().map { word -> word.escapedForRegex() } +
            listOfNotNull(BUILD_NUMBER_PATTERN.takeIf { _ -> it.buildNumber })
        val extra = allowed.takeIf { words -> words.isNotEmpty() }
            ?.joinToString("|", prefix = "(?:[-_](?:", postfix = "))*")
            .orEmpty()
        ReleaseFamily(
            name = prettifyRepoName(it.stem),
            variant = variantOf(listOfNotNull(it.stem, it.channel).joinToString("-")),
            keyword = null,
            latest = it.latest,
            apkFilter = "^${it.stem.escapedForRegex()}$extra[-_]v?\\d" + channelSuffix(it.channel),
        )
    }
}

// These distributions can share both the APK prefix and the Android package name.
private val CHANNEL = Regex("""-(nonroot-embedded|official)\.apk$""", RegexOption.IGNORE_CASE)

internal fun apkChannel(name: String?): String? =
    name?.let { CHANNEL.find(it)?.groupValues?.get(1)?.lowercase() }

private fun channelSuffix(channel: String?): String = channel?.let { """.*-$it\.apk$""" }.orEmpty()

internal fun String.isChannelFilter(): Boolean =
    endsWith(channelSuffix("nonroot-embedded")) || endsWith(channelSuffix("official"))

// Upgrade only the exact generated filter, keeping existing source keys and user regexes intact.
internal fun pinnedChannelFilter(file: String, variant: String, filter: String): String? {
    val channel = apkChannel(file) ?: return null
    val stem = apkName(file)?.stem ?: return null
    if (variant != variantOf(stem) || !filter.equals("^${stem.escapedForRegex()}[-_]v?\\d", true)) return null
    return filter + channelSuffix(channel)
}

/** An APK's file name split into what names the app ([stem], as written) and the architecture,
 *  build-type or flavour words after it and before the version ([extraWords], lower case), a build
 *  number among them aside ([hasBuildNumber]). */
private class ApkName(val stem: String, val extraWords: List<String>, val hasBuildNumber: Boolean)

/** [ApkName] of [fileName], or null when it carries no version or nothing but such words before it. */
private fun apkName(fileName: String): ApkName? {
    val version = VERSION_IN_APK_NAME.find(fileName) ?: return null
    val prefix = fileName.substring(0, version.range.first)
    val words = NAME_WORD.findAll(prefix).toList()
    val kept = words.indexOfLast { !it.value.isBuildWord() } + 1
    if (kept == 0) return null
    val extra = words.drop(kept).map { it.value }
    return ApkName(
        stem = prefix.substring(0, words[kept - 1].range.last + 1),
        extraWords = extra.filterNot(BUILD_NUMBER::matches).map { it.lowercase() },
        hasBuildNumber = extra.any(BUILD_NUMBER::matches),
    )
}

/** A version in an APK name: separated from the name before it, "v"-prefixed or not, with at least one
 *  dot, so an architecture such as "x86_64" or "arm64" is never taken for one. */
private val VERSION_IN_APK_NAME = Regex("""(?<=[-_])[vV]?\d+(?:\.\d+)+""")

private val NAME_WORD = Regex("[^-_]+")

private fun String.isBuildWord(): Boolean =
    lowercase().let { it in BUILD_WORDS || it in ABI_WORDS } || BUILD_NUMBER.matches(this)

/** A build number written before the version ("v164" in "net.gsantner.markor-v164-2.16.1.apk"): it tells
 *  one build of the app from the next, and two builds of a release apart, never two apps. */
private val BUILD_NUMBER = Regex("""[vV]?\d+""")

/** [BUILD_NUMBER] as written in an APK filter. */
private const val BUILD_NUMBER_PATTERN = "[vV]?\\d+"

/** Words telling builds of one app apart rather than naming it: build types and store flavours. */
private val BUILD_WORDS = setOf(
    "release", "debug", "signed", "unsigned", "universal", "app", "apk", "android", "all", "noarch",
    "fdroid", "foss", "libre", "play", "gplay", "googleplay", "github", "store", "gms", "nogms", "huawei",
)

private val ABI_WORDS = setOf("arm64", "v8a", "arm", "v7a", "armeabi", "x86", "64", "aarch64", "armv7")

/** [this] as a regular expression matching itself: a backslash before anything that is not a letter, a
 *  digit, a hyphen or an underscore, readable in the filter field where it is shown ("^meesho-debakarr"
 *  stays as is). */
internal fun String.escapedForRegex(): String = buildString {
    for (char in this@escapedForRegex) {
        if (!char.isLetterOrDigit() && char != '-' && char != '_') append('\\')
        append(char)
    }
}

/**
 * The (apk, include, exclude) filters pinning a source to [family], one of this list, starting from
 * what the user already typed: a family told apart by its APK name replaces the APK filter with its own,
 * a marked family replaces the include list with its own keyword, and the unmarked one keeps it and
 * excludes every other family's keyword instead.
 */
fun List<ReleaseFamily>.filtersFor(
    family: ReleaseFamily,
    apk: String,
    include: String,
    exclude: String,
): Triple<String, String, String> {
    family.apkFilter?.let { return Triple(it, include, exclude) }
    family.keyword?.let { return Triple(apk, it, exclude) }
    val excluded = listOf(exclude.trim()).filter { it.isNotEmpty() } + mapNotNull { it.keyword }
    return Triple(apk, include, excluded.joinToString(", "))
}

/**
 * Whether [app], a source of the same repository, already follows [family]: by its [ExternalApp.variant],
 * or, for a source added before variants existed, by the filter that pins it there.
 */
fun ReleaseFamily.isFollowedBy(app: ExternalApp): Boolean = when {
    apkFilter != null && apkFilter.isChannelFilter() -> apkFilter.equals(app.apkFilter, ignoreCase = true) || app.variant == variant
    app.variant.isNotEmpty() -> app.variant == variant
    apkFilter != null -> app.apkFilter == apkFilter
    keyword != null -> app.versionIncludeFilter.equals(keyword, ignoreCase = true)
    else -> false
}

// Megurine used seven codenames for successive 2.0.0 builds, not separate apps.
// Check the APK too: suffixes alone can identify real apps (e.g. Bitwarden).
private val MEGURINE_CODENAME = Regex("v2[.]0[.]0-(Teto|Miku|Len|Kaito|Luka|Meiko|Rin)")

private fun Release.isMegurineCodename(): Boolean {
    if (!MEGURINE_CODENAME.matches(tag)) return false
    val apk = assets.singleOrNull { it.name.endsWith(".apk", ignoreCase = true) } ?: return false
    return apk.name == "Megurine-$tag-release.apk" || apk.name == "Megurine-${tag.removePrefix("v")}-release.apk"
}

/** What a tag carries besides its version: [name] and [keyword] are both null for an unmarked tag. */
private class TagMarker(val name: String?, val keyword: String?)

private val UNMARKED = TagMarker(name = null, keyword = null)

/**
 * What tells this tag's app apart: the text before the version number (keyword kept up to the version's
 * own "v", so "photos-v" doesn't also match "photos-desktop-v"), else a word after it that isn't a
 * pre-release qualifier ("-bwa", but not "-rc" or "-beta.2"). [UNMARKED] when there is neither, null
 * when the tag carries no version number at all.
 */
private fun tagMarker(tag: String, pattern: Regex = VERSION_IN_TAG): TagMarker? {
    val version = pattern.find(tag) ?: return null
    val rawPrefix = tag.substring(0, version.range.first)
    // A lone "v" is the version's own marker cut off by a separator ("v.2.5.5"), not an app's name.
    val prefixName = rawPrefix.trim(*SEPARATORS).takeUnless { it.equals("v", ignoreCase = true) }.orEmpty()
    if (prefixName.isNotEmpty() && prefixName.lowercase() !in NEUTRAL_PREFIXES) {
        val versionV = version.value.takeWhile { it == 'v' || it == 'V' }
        return TagMarker(prefixName, rawPrefix + versionV)
    }
    val suffix = tag.substring(version.range.last + 1)
    val token = suffix.split(*SEPARATORS)
        .firstOrNull { it.isNotEmpty() && !it.all(Char::isDigit) && !PRERELEASE_QUALIFIER.matches(it) }
        ?: return UNMARKED
    val at = suffix.indexOf(token)
    val keyword = if (at > 0) suffix.substring(at - 1, at + token.length) else token
    return TagMarker(token, keyword)
}

// A three-part version can follow the app name directly (AppManager14.102.170).
// Keep requiring a boundary for short numbers, e.g. the 2 in "player2-v1.0".
private val LEGACY_VERSION_IN_TAG = Regex("""(?<![A-Za-z0-9])[vV]?\d+(?:\.\d+)*""")
private val VERSION_IN_TAG = Regex(LEGACY_VERSION_IN_TAG.pattern + """|(?<=[A-Za-z])\d+(?:\.\d+){2,}""")

/**
 * Old family detection started at the minor number and saved e.g. "AppManager13.".
 * Repair only the matching generated keyword and variant pair. The variant itself is
 * part of the persisted update-source key and must stay unchanged.
 */
internal fun correctedFamilyKeyword(tag: String, variant: String, include: String): String? {
    if (variant.isEmpty() || !include.endsWith('.')) return null
    val old = tagMarker(tag, LEGACY_VERSION_IN_TAG) ?: return null
    if (old.keyword != include || old.name == null || variantOf(prettifyRepoName(old.name)) != variant) return null
    return tagMarker(tag)?.keyword?.takeIf { it != include && include.startsWith(it) }
}

private val SEPARATORS = charArrayOf('-', '_', '.', '+', '/', ' ')

/** Prefixes naming no app, only the act of releasing ("release-1.2" is the same app as "v1.3"). */
private val NEUTRAL_PREFIXES = setOf("release", "rel", "version", "ver", "tag", "build", "stable")

/** Suffix words qualifying a build of the same app rather than naming another one. */
private val PRERELEASE_QUALIFIER = Regex(
    "(rc|beta|alpha|a|b|pre|preview|dev|snapshot|nightly|canary|test|hotfix|fix|patch|build|release|" +
        "final|stable|r)\\d*",
    RegexOption.IGNORE_CASE,
)
