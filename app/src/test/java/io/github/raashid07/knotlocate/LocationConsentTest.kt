package io.github.raashid07.knotlocate

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationConsentTest {
    private val consent = LocationConsent()

    @Test
    fun allowingAProtectedLocationDoesNotAllowTheRealOne() {
        consent.record("a.example", incognito = false, real = false, allowed = true)
        assertEquals(true, consent.answer("a.example", false, real = false))
        assertNull(consent.answer("a.example", false, real = true))
        consent.record("a.example", incognito = false, real = true, allowed = false)
        assertEquals(true, consent.answer("a.example", false, real = false))
        assertEquals(false, consent.answer("a.example", false, real = true))
    }

    @Test
    fun theRealAnswersCarryOverOnlyInTheSaferDirection() {
        consent.record("yes.example", false, real = true, allowed = true)
        assertEquals(true, consent.answer("yes.example", false, real = false))
        consent.record("no.example", false, real = false, allowed = false)
        assertEquals(false, consent.answer("no.example", false, real = true))
    }

    @Test
    fun incognitoAnswersStayInIncognitoAndCanBeForgotten() {
        consent.record("a.example", incognito = true, real = false, allowed = true)
        assertNull(consent.answer("a.example", incognito = false, real = false))
        consent.clearIncognito()
        assertNull(consent.answer("a.example", incognito = true, real = false))
    }
}
