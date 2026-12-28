package com.simplechat.app.ui.adventure

import org.junit.Assert.assertEquals
import org.junit.Test

class AdventureTreeSwipeTest {
    @Test
    fun leavesVerticalReadingRightwardDragsAndDiagonalsToTheList() {
        assertEquals(TreeSwipeIntent.PASS, treeSwipeIntent(-3f, -15f, 8f))
        assertEquals(TreeSwipeIntent.PASS, treeSwipeIntent(14f, 1f, 8f))
        assertEquals(TreeSwipeIntent.PASS, treeSwipeIntent(-13f, 10f, 8f))
    }

    @Test
    fun onlyClaimsLeftwardMovementAfterTouchSlop() {
        assertEquals(TreeSwipeIntent.WAIT, treeSwipeIntent(-6f, 2f, 8f))
        assertEquals(TreeSwipeIntent.OPEN, treeSwipeIntent(-14f, -10f, 8f))
    }
}
