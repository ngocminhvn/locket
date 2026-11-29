package com.locket.app.model

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class BirthdayTest {
    @Test fun validatesMonthAndDay() {
        assertEquals(29, decodeBirthday(229)?.dayOfMonth)
        listOf(0, 100, 230, 431, 1232, 1301).forEach { assertNull(decodeBirthday(it)) }
        assertEquals(12, decodeBirthday(1231)?.monthValue)
    }

    @Test fun requiresExplicitVisibilityForFriends() {
        fun parse(json: String, shared: Boolean = true) =
            parseBirthday(JsonParser.parseString(json).asJsonObject, shared)
        assertEquals(105, parse("""{"available_birthday":true,"birthday":{"encoded_mdd":105}}"""))
        assertNull(parse("""{"available_birthday":false,"birthday":{"encoded_mdd":105}}"""))
        assertNull(parse("""{"birthday":{"encoded_mdd":105}}"""))
        assertNull(parse("""{"available_birthday":"true","birthday":{"encoded_mdd":105}}"""))
        assertNull(parse("""{"available_birthday":true,"birthday":null}"""))
        assertEquals(105, parse("""{"birthday":{"encoded_mdd":105}}""", false))
    }
}
