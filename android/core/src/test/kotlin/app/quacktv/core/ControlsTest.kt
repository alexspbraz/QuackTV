package app.quacktv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlsTest {
    @Test fun theLastChannelButtonGoesBack() {
        org.junit.Assert.assertEquals(RemoteAction.LastChannel, remoteAction(229))
        org.junit.Assert.assertEquals(RemoteAction.LastChannel, remoteAction(229, seekable = true))
    }

    private fun packet(vararg head: Int) = ByteArray(200).also { b -> head.forEachIndexed { i, v -> b[i] = v.toByte() } }

    @Test fun findsTheMediaInADatagram() {
        assertEquals(0, rtpPayloadOffset(packet(0x47), 188)) // raw transport stream
        assertEquals(12, rtpPayloadOffset(packet(0x80, 33), 200))
        assertEquals(20, rtpPayloadOffset(packet(0x82, 33), 200)) // two contributing sources
        val extended = packet(0x90, 33).also { it[15] = 2 } // extension of two words
        assertEquals(24, rtpPayloadOffset(extended, 200))
        assertEquals(0, rtpPayloadOffset(packet(0x80), 5))
    }

    @Test fun mapsRemoteButtons() {
        assertEquals(RemoteAction.ShowBanner, remoteAction(23))
        assertEquals(RemoteAction.NextChannel, remoteAction(166))
        assertEquals(RemoteAction.Digit(0), remoteAction(7))
        assertEquals(RemoteAction.Digit(9), remoteAction(153))
        assertNull(remoteAction(4)) // BACK
        assertNull(remoteAction(24)) // volume stays with the system
    }

    @Test fun filmsSkipWithLeftAndRight() {
        assertEquals(RemoteAction.Seek(-10), remoteAction(21, seekable = true))
        assertEquals(RemoteAction.Seek(10), remoteAction(22, seekable = true))
        assertEquals(RemoteAction.QuickSettings, remoteAction(20, seekable = true))
        assertEquals(RemoteAction.NextChannel, remoteAction(166, seekable = true)) // CH+
        assertEquals(RemoteAction.ChannelList, remoteAction(21))
        assertNull(remoteAction(90))
    }

    @Test fun resumesOnlyPartWatchedFilms() {
        val hour = 3_600_000L
        assertNull(resumeAt(29_000, hour))
        assertEquals(30_000L, resumeAt(30_000, hour))
        assertEquals(600_000L, resumeAt(600_000, hour))
        assertNull(resumeAt(hour - 60_000, hour)) // credits
        assertNull(resumeAt(600_000, 0)) // length unknown
        assertEquals(59_000L, resumeAt(59_000, 120_000))
        assertNull(resumeAt(61_000, 120_000))
        assertNull(resumeAt(50_000, 119_000)) // a clip
    }

    @Test fun guideCursorStepsThroughProgrammes() {
        val row = listOf(Slot(0, 100), Slot(100, 300), Slot(5000, 6000))
        assertEquals(100L, GuideCursor.right(row, 50))
        assertEquals(300L, GuideCursor.right(row, 150))
        assertEquals(5000L, GuideCursor.right(row, 400)) // from a gap to the next programme
        assertEquals(0L, GuideCursor.left(row, 150))
        assertEquals(3200L, GuideCursor.left(row, 5500)) // a gap before: half an hour back
        assertEquals(1800L, GuideCursor.right(emptyList(), 0))
    }

    @Test fun guideDaysStayOnHalfHoursAndInRange() {
        val day = 86_400L
        val now = 100 * day + 1000
        assertEquals(101 * day, GuideCursor.day(100 * day, 1, now))
        assertEquals(99 * day, GuideCursor.day(100 * day, -1, now)) // the oldest there is, on a half hour
        assertEquals(99 * day, GuideCursor.day(99 * day, -1, now))
        assertEquals(107 * day, GuideCursor.day(107 * day, 1, now))
    }

    @Test fun guideLeftLeavesAtNowButWalksThroughYesterday() {
        val day = 86_400L
        val now = 100 * day + 1000
        assertNull(GuideCursor.back(emptyList(), now, 100 * day, now))
        // Yesterday goes further back, and never jumps forward to today.
        val yesterday = now - 40_000
        assertEquals(yesterday - 1800, GuideCursor.back(emptyList(), yesterday, yesterday - 600, now))
        assertNull(GuideCursor.back(emptyList(), now - day, now - day - 600, now))
        // A long programme that began hours ago does not pull the cursor there from the future.
        assertEquals(now - 3600, GuideCursor.back(listOf(Slot(now - 20_000, now + 5000)), now + 4000, 100 * day - 7200, now))
    }
}
