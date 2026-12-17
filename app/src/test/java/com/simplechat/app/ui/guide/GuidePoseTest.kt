package com.simplechat.app.ui.guide

import com.simplechat.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GuidePoseTest {
    @Test fun idlePortraitFollowsLocalHoursAcrossMidnight() {
        val expected = listOf(
            0..5 to GuidePose.Night,
            6..8 to GuidePose.Wake,
            9..11 to GuidePose.Morning,
            12..13 to GuidePose.Lunch,
            14..17 to GuidePose.Afternoon,
            18..21 to GuidePose.Evening,
            22..23 to GuidePose.Night,
        )
        for ((hours, pose) in expected) {
            for (hour in hours) assertEquals("hour $hour", pose, timePose(hour))
        }
    }

    @Test fun allGuidePosesUseDedicatedNonPlaceholderDrawables() {
        val poses = GuidePose.entries
        assertEquals(18, poses.size)
        for (pose in poses) {
            assertFalse("GuidePose.$pose should not be marked placeholder", pose.placeholder)
        }
        assertEquals(poses.size, poses.map { it.art }.toSet().size)
        assertEquals(R.drawable.guide_pose_wake, GuidePose.Wake.art)
        assertEquals(R.drawable.guide_pose_morning, GuidePose.Morning.art)
        assertEquals(R.drawable.guide_pose_lunch, GuidePose.Lunch.art)
        assertEquals(R.drawable.guide_pose_afternoon, GuidePose.Afternoon.art)
        assertEquals(R.drawable.guide_pose_evening, GuidePose.Evening.art)
        assertEquals(R.drawable.guide_pose_night, GuidePose.Night.art)
        assertEquals(R.drawable.guide_pose_memory, GuidePose.Memory.art)
        assertEquals(R.drawable.guide_pose_compression, GuidePose.Compression.art)
        assertEquals(R.drawable.guide_pose_binding, GuidePose.Binding.art)
        assertEquals(R.drawable.guide_pose_check_in, GuidePose.CheckIn.art)
        assertEquals(R.drawable.guide_pose_welcome, GuidePose.Welcome.art)
        assertEquals(R.drawable.guide_pose_introduce, GuidePose.Introduce.art)
        assertEquals(R.drawable.guide_pose_write, GuidePose.Write.art)
        assertEquals(R.drawable.guide_pose_hold, GuidePose.Hold.art)
        assertEquals(R.drawable.guide_pose_new_chat, GuidePose.NewChat.art)
        assertEquals(R.drawable.guide_pose_tools, GuidePose.Tools.art)
        assertEquals(R.drawable.guide_pose_setup, GuidePose.Setup.art)
        assertEquals(R.drawable.guide_pose_ready, GuidePose.Ready.art)
    }
}
