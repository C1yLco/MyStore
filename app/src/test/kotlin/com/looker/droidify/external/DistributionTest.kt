package com.looker.droidify.external

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DistributionTest {
    private val app = ExternalApp(owner = "ldxm666", repo = "MapAdKiller")
    private val files = listOf(
        "amap-17.06.0.2020-official.apk",
        "Amap-2.4.1.1-nonroot-embedded.apk",
        "Baidu-2.4.1.1-nonroot-embedded.apk",
        "Tencent-2.4.1.1-nonroot-embedded.apk",
        "Mapadkiller-lsp-v2.4.1.1.apk",
    )
    private val release = Release("v2.4.1.1", null, false, files.map { ReleaseAsset(it, it) })

    @Test
    fun `map builds are separate even across mixed tag formats`() {
        val families = appFamilies(listOf(release, release.copy(tag = "v2.3.5.step2")), app.repo)
        assertEquals(files.size, families.map { it.variant }.distinct().size)
        assertEquals(files, families.map { release.apkFileName(emptyList(), it.apkFilter) })
        assertEquals(
            listOf("高德地图", "高德地图", "百度地图", "腾讯地图", "MapAdKiller"),
            families.map { app.familyAlias(it.variant) },
        )
        assertNull(app.copy(owner = "other").familyAlias("tencent"))
        val embedded = families[1]
        assertEquals(embedded.variant, embedded.copy(name = "高德地图").variant)
        val missing = release.copy(assets = release.assets.filterNot { it.name == files[1] })
        assertNull(missing.apkFileName(emptyList(), embedded.apkFilter))
        assertFalse(missing.hasApkMatchingFilter(embedded.apkFilter))
    }

    @Test
    fun `existing embedded subscription stays pinned without overwriting user filters`() {
        val filter = pinnedChannelFilter(files[1], "amap", "^amap[-_]v?\\d")
        val old = app.copy(variant = "amap", apkFilter = filter)
        assertEquals(files[1], release.apkFileName(emptyList(), filter))
        val followed = apkFamilies(listOf(release)).filter { it.isFollowedBy(old) }
        assertEquals(listOf("amap-nonroot-embedded"), followed.map { it.variant })
        assertNull(pinnedChannelFilter(files[1], "amap", "custom"))
    }

    @Test
    fun `digest compares reuploads and remains compatible with stored timestamps`() {
        val digest = "sha256:" + "a".repeat(64)
        fun token(time: String) = release.copy(
            assets = listOf(release.assets.first().copy(updatedAt = time, digest = digest)),
        ).apkVersionToken(emptyList())!!
        assertTrue(sameApkToken(token("a"), token("b")))
        assertTrue(sameApkToken("a", token("a")))
        assertFalse(sameApkToken("a", token("b")))
        assertFalse(sameApkToken(token("a"), "b|sha256:" + "b".repeat(64)))
    }
}
