package io.github.raashid07.knotlocate

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsValidationTest {
    private fun base() = JSONObject(LGStore.DEFAULT_JSON)

    @Test
    fun defaultsAreValid() = assertNull(LGStore.validate(base()))

    @Test
    fun rejectsBadLevelNames() {
        assertNotNull(LGStore.validate(base().put("defaultLevel", "none")))
        val st = base()
        st.getJSONObject("domainLevel").put("evil.com", "nonexistent")
        assertNotNull(LGStore.validate(st))
    }

    @Test
    fun rejectsOutOfRangeOrNonsenseNumbers() {
        assertNotNull(LGStore.validate(base().put("epsilon", 0)))
        assertNotNull(LGStore.validate(base().put("epsilon", -3)))
        assertNotNull(LGStore.validate(base().put("fixedPos", JSONObject().put("latitude", 95).put("longitude", 0))))
        val st = base()
        st.getJSONObject("levels").getJSONObject("low").put("radius", 0)
        assertNotNull(LGStore.validate(st))
    }

    @Test
    fun rejectsWrongTypesAndMissingKeys() {
        assertNotNull(LGStore.validate(base().put("paused", "yes")))
        val st = base()
        st.remove("levels")
        assertNotNull(LGStore.validate(st))
        assertNotNull(LGStore.validate(JSONObject("{}")))
    }

    @Test
    fun acceptsAllKnownLevelsPerDomain() {
        val st = base()
        for (l in listOf("low", "medium", "high", "real", "fixed")) st.getJSONObject("domainLevel").put("$l.example.com", l)
        assertEquals(null, LGStore.validate(st))
    }
}
