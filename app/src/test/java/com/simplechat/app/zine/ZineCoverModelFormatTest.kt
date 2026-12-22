package com.simplechat.app.zine

import com.simplechat.app.media.MonetwlCoverConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineCoverModelFormatTest {
    @Test
    fun formatsSupportedGptImageCoverModelsWithHostTags() {
        val defaultInfo = formatCoverModelLabel(MonetwlCoverConfig.DEFAULT_MODEL)
        assertTrue(defaultInfo.isFormatted)
        assertEquals("GPT Image 2.6 · Sunburst", defaultInfo.title)
        assertEquals("Official", defaultInfo.hostTag)
        assertEquals("GPT Image 2.6 · Sunburst (Official)", defaultInfo.summaryText)

        val azureInfo = formatCoverModelLabel("gpt-image-2.6-flare-azure")
        assertTrue(azureInfo.isFormatted)
        assertEquals("GPT Image 2.6 · Flare", azureInfo.title)
        assertEquals("Azure", azureInfo.hostTag)
        assertEquals("GPT Image 2.6 · Flare (Azure)", azureInfo.summaryText)

        val v25Info = formatCoverModelLabel("gpt-image-2.5-sunburst-azure")
        assertTrue(v25Info.isFormatted)
        assertEquals("GPT Image 2.5 · Sunburst", v25Info.title)
        assertEquals("Azure", v25Info.hostTag)

        val v2Info = formatCoverModelLabel("gpt-image-2-official")
        assertTrue(v2Info.isFormatted)
        assertEquals("GPT Image 2", v2Info.title)
        assertEquals("Official", v2Info.hostTag)
        assertEquals("GPT Image 2 (Official)", v2Info.summaryText)
    }

    @Test
    fun fallsBackGracefullyForRetiredOrCustomModelIds() {
        val retired = formatCoverModelLabel("  gpt-image-retired  ")
        assertFalse(retired.isFormatted)
        assertEquals("gpt-image-retired", retired.title)
        assertEquals("gpt-image-retired", retired.rawId)
        assertEquals("gpt-image-retired", retired.summaryText)
        assertNull(retired.hostTag)

        val custom = formatCoverModelLabel("imagen-4-ultra")
        assertFalse(custom.isFormatted)
        assertEquals("imagen-4-ultra", custom.title)
        assertNull(custom.hostTag)
    }
}
