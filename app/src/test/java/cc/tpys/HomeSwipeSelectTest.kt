package cc.tpys

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeSwipeSelectTest {
    private val all = listOf("a", "b", "c", "d", "e")

    @Test
    fun noAnchorSelectsOnlyTarget() {
        assertEquals(listOf("c"), rangeSelectKeys(all, null, "c"))
    }

    @Test
    fun anchorAboveTargetSelectsInclusiveRange() {
        assertEquals(listOf("b", "c", "d"), rangeSelectKeys(all, "b", "d"))
    }

    @Test
    fun anchorBelowTargetSelectsUpwardInclusiveRange() {
        assertEquals(listOf("b", "c", "d"), rangeSelectKeys(all, "d", "b"))
    }

    @Test
    fun missingAnchorFallsBackToTargetOnly() {
        assertEquals(listOf("d"), rangeSelectKeys(all, "gone", "d"))
    }

    @Test
    fun sameRowAsAnchorSelectsJustThatRow() {
        assertEquals(listOf("c"), rangeSelectKeys(all, "c", "c"))
    }

    @Test
    fun missingTargetReturnsEmpty() {
        assertEquals(emptyList<String>(), rangeSelectKeys(all, "b", "gone"))
    }
}
