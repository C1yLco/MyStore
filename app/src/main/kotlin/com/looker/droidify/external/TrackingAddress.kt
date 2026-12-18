package com.looker.droidify.external

import java.net.URI
import java.net.URISyntaxException

/** Accept the same project links and owner/repo shorthand as Add, without storing query or fragment. */
internal fun trackingAddress(input: String): String? {
    val address = input.trim().substringBefore('?').substringBefore('#')
    val ref = parseExternalSource(address) ?: return null
    val first = address.substringBefore('/')
    val uri = try {
        URI(if ("://" !in address && '.' in first) "https://$address" else address)
    } catch (_: URISyntaxException) {
        return null
    }
    if (uri.scheme != null || uri.rawAuthority != null) {
        if (uri.scheme?.lowercase() !in listOf("http", "https") || uri.host?.contains('.') != true ||
            uri.userInfo != null || uri.port > 65535
        ) return null
        val host = uri.host.lowercase()
        ref.provider?.let { provider ->
            val expected = publicHost(provider)
            if (host !in listOf(expected, "www.$expected", "api.github.com")) return null
        }
    } else if (address.startsWith('/') || "//" in address) {
        return null
    }
    if ((ref.owner.split('/') + ref.repo).any { it == "." || it == ".." || it.isBlank() }) return null
    return address
}

internal fun ExternalApp.retarget(ref: ExternalSourceRef): ExternalApp {
    val moved = copy(
        provider = requireNotNull(ref.provider),
        host = ref.host,
        owner = ref.owner,
        repo = ref.repo,
        latestTag = null,
        latestApkToken = null,
        latestApkName = null,
        latestApkSize = null,
        latestApkUrl = null,
        latestReleaseAt = null,
        latestApkSigners = emptyList(),
        apkSignersFrom = null,
        apkReadFrom = null,
        apkLabel = null,
        repoIconUrl = repoIconUrl.takeIf { iconOverridden },
        iconChecked = iconOverridden,
        adaptiveIconChecked = iconOverridden,
        supportsTelevision = false,
        tvChecked = false,
        movedFromAccountRepo = movedFromAccountRepo ?: repoKey.takeIf { accountKey != null },
        accountKey = null,
        curated = false,
        curatedTv = false,
    )
    return if (hasAutomaticLabel) moved.copy(label = moved.defaultLabel) else moved
}
