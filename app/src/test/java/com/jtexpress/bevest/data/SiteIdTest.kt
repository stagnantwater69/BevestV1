package com.jtexpress.bevest.data

import com.jtexpress.bevest.data.repository.ProjectRepositoryImpl.Companion.siteIdFor
import org.junit.Assert.assertEquals
import org.junit.Test

/** Site IDs must match what the web portal makes, so a site looks the same on both. */
class SiteIdTest {

    @Test
    fun `name becomes capitals with dashes plus five characters of the random id`() {
        assertEquals("TOWER-A-ABC12", siteIdFor("Tower A", "abc12xyz"))
    }

    @Test
    fun `punctuation and spaces collapse to single dashes and the ends are trimmed`() {
        assertEquals("BGC-PHASE-2-QWERT", siteIdFor("  BGC — Phase #2!! ", "qwerty"))
    }

    @Test
    fun `the name part is cut to sixteen characters`() {
        assertEquals("MAKATI-SKYLINE-R-ZZZZZ", siteIdFor("Makati Skyline Residences", "zzzzz9"))
    }

    @Test
    fun `a name with no letters or digits falls back to SITE`() {
        assertEquals("SITE-A1B2C", siteIdFor("!!!", "a1b2c3"))
    }
}
