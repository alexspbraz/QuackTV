package app.quacktv.core

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusTest {
    @Test fun whatIsReported() {
        assertEquals("idle", playerStatus(false, false, false, true))
        assertEquals("buffering", playerStatus(true, false, true, true))
        assertEquals("playing", playerStatus(true, true, false, true))
        assertEquals("error", playerStatus(true, false, false, true))
        assertEquals("paused", playerStatus(true, false, false, false))
    }
}
