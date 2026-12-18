package com.jtexpress.bevest.ui.contractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteValidationTest {

    @Test
    fun `a name alone is enough`() {
        assertTrue(validateSite("Tower A", "", "").isEmpty())
    }

    @Test
    fun `a blank name is rejected`() {
        assertEquals(setOf("name"), validateSite("  ", "", "").keys)
    }

    @Test
    fun `the start date must be a real yyyy-MM-dd date`() {
        assertTrue(validateSite("A", "2026-12-31", "").isEmpty())
        assertEquals(setOf("startDate"), validateSite("A", "31/12/2026", "").keys)
        assertEquals(setOf("startDate"), validateSite("A", "2026-02-30", "").keys)
    }

    @Test
    fun `duration must be 1 to 240 months`() {
        assertTrue(validateSite("A", "", "18").isEmpty())
        assertEquals(setOf("durationMonths"), validateSite("A", "", "0").keys)
        assertEquals(setOf("durationMonths"), validateSite("A", "", "241").keys)
    }
}
