package com.looker.droidify.data

import com.looker.droidify.external.ExternalApp
import kotlin.test.Test
import kotlin.test.assertEquals

class SelfUpdateOffersTest {
    private val own = "com.c1ylco.mystore"
    private val current = ExternalApp(owner = "C1yLco", repo = "MyStore", packageName = own)
    private val legacy = current.copy(repo = "Omnify")
    private val other = current.copy(owner = "C2CWL", repo = "MycStore", packageName = "com.c2cwl.mycstore")

    @Test
    fun `five offers for four apps count and enqueue self once`() {
        val gallery = other.copy(repo = "CMyGallery", packageName = "example.gallery")
        val camera = other.copy(repo = "Camera", packageName = "example.camera")
        val apps = listOf(legacy, gallery, camera, other, current)
        val selected = apps.singleSelfUpdate(own)
        assertEquals(listOf(current, gallery, camera, other), selected)
        assertEquals(4, PendingUpdateSet(emptyMap(), selected, emptyMap()).count)
    }

    @Test
    fun `keep freshest built-in offer and preserve unrelated variants`() {
        val fresh = legacy.copy(latestReleaseAt = 123L)
        val variant = other.copy(variant = "beta", packageName = "example.beta")
        val apps = listOf(current, other, fresh, fresh, variant)
        assertEquals(listOf(fresh, other, variant), apps.singleSelfUpdate(own))
        assertEquals(listOf(legacy), listOf(legacy).singleSelfUpdate(own))
    }
}
