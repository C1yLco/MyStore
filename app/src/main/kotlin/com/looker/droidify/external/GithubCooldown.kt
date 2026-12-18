package com.looker.droidify.external

/** Epoch seconds. A plain 403 can be a permission error specific to one repository. */
internal fun githubRetryAt(
    status: Int,
    remaining: Int?,
    reset: Long?,
    retryAfter: Long?,
    now: Long,
): Long? {
    if (status != 429 && !(status == 403 && (remaining == 0 || retryAfter != null))) return null
    val quotaReset = reset?.takeIf { remaining == 0 && it > now }
    val retry = retryAfter?.takeIf { it > 0 }?.let { now + it }
    return maxOf(quotaReset ?: 0L, retry ?: 0L).takeIf { it > now }
        ?: if (status == 429) now + 60 else null
}
