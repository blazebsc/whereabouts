package app.paralino.android

import app.paralino.core.domain.speedlimit.SpeedLimitIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedLimitPackTest {

    @Test
    fun parsesAndLooksUpNearestCell() {
        val index = SpeedLimitIndex.parse(
            "#whereabouts-speedlimits v1 cell=0.0005\n" +
                "102000,10000,50\n" +
                "102001,10000,70\n"
        )
        assertNotNull(index)
        assertEquals(50, index!!.limitAt(51.0001, 5.0001))
        assertEquals(70, index.limitAt(51.0006, 5.0001))
        assertNull(index.limitAt(51.01, 5.01))
    }

    @Test
    fun rejectsGarbageOrEmpty() {
        assertNull(SpeedLimitIndex.parse("not a pack"))
        assertNull(SpeedLimitIndex.parse("#whereabouts-speedlimits v1 cell=0.0005\n"))
    }
}
