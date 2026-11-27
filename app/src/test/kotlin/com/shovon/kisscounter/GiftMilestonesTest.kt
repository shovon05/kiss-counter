package com.shovon.kisscounter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GiftMilestonesTest {

    @Test
    fun `returns dedicated milestone messages for special kiss counts`() {
        assertEquals("Waiting for the very first kiss...", GiftMilestones.messageForCount(0))
        assertEquals("First kiss! The sweetest beginning.", GiftMilestones.messageForCount(1))
        assertEquals("100 kisses! Century of love unlocked!", GiftMilestones.messageForCount(100))
        assertEquals("1,000 kisses! You are my favorite person in the world.", GiftMilestones.messageForCount(1000))
    }

    @Test
    fun `returns non-empty sweet message for arbitrary positive counts`() {
        for (count in 1..200) {
            assertTrue(GiftMilestones.messageForCount(count).isNotBlank())
        }
    }
}
