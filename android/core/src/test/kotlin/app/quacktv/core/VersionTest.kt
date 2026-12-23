package app.quacktv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class VersionTest {
    private fun key(name: String) = ChannelMatcher.version(name).key

    @Test
    fun qualityDoesNotMakeAnotherChannel() {
        assertEquals(key("TVI"), key("TVI SD"))
        assertEquals(key("TVI HD"), key("TVI 4K"))
        assertEquals(key("PT: TVI FHD"), key("PT| TVI"))
    }

    @Test
    fun differentChannelsStayApart() {
        assertNotEquals(key("Sports 1"), key("Sports 2"))
        assertNotEquals(key("TVI"), key("TVI +1"))
        assertNotEquals(key("PT: Sports 1"), key("UK: Sports 1"))
        assertNotEquals(key("Sports 1 (UK)"), key("Sports 1 (PT)"))
        assertNotEquals(key("[UK] Sports 1"), key("[PT] Sports 1"))
        assertNotEquals(key("TVI"), key("TVI (+1)"))
        assertEquals(3, ChannelMatcher.version("TVI [4K]").rank)
    }

    @Test
    fun hdIsTriedFirstAnd4kLast() = assertEquals(
        listOf("TVI HD", "TVI", "TVI SD", "TVI 4K"),
        listOf("TVI 4K", "TVI SD", "TVI", "TVI HD").sortedBy { ChannelMatcher.version(it).rank },
    )
}
