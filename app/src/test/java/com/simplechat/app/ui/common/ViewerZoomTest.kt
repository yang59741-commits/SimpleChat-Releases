package com.simplechat.app.ui.common

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerZoomTest {
    @Test
    fun offCenterAnchorStaysOverTheSameImagePointAfterPanning() {
        val viewport = IntSize(400, 300)
        val anchor = Offset(340f, 190f)
        val pan = Offset(30f, -10f)
        val enlarged = anchoredZoomPan(pan, anchor, viewport, ratio = 2f)

        assertEquals(Offset(-80f, -60f), enlarged)
        assertEquals(pan, anchoredZoomPan(enlarged, anchor, viewport, ratio = 0.5f))
    }
}
