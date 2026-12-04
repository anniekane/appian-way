package com.annie.appianway.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProtocolTest {

    @Test
    fun usernamesAreComparedInLowerCaseAndWithoutTheSpacesAround() {
        assertEquals("john.smith", AccountRules.normalizeUsername("  John.Smith "))
        assertNull(AccountRules.usernameProblem("john.smith"))
        assertNull(AccountRules.usernameProblem("a-b_c.9"))
        assertNull(AccountRules.usernameProblem("7up"))
    }

    @Test
    fun aUsernameThatWillNotDoIsSaidToBeSo() {
        assertNotNull(AccountRules.usernameProblem("ab"))
        assertNotNull(AccountRules.usernameProblem("a".repeat(AccountRules.MAX_USERNAME_LENGTH + 1)))
        assertNotNull(AccountRules.usernameProblem("john smith"))
        assertNotNull(AccountRules.usernameProblem(".john"))
        assertNotNull(AccountRules.usernameProblem("john@home"))
        assertNotNull(AccountRules.usernameProblem("John"), "what is checked is normalized form")
    }

    @Test
    fun aPasswordIsJudgedByItsLengthAndNotByItsCharacters() {
        assertNull(AccountRules.passwordProblem("correct horse battery staple"))
        assertNull(AccountRules.passwordProblem("abcdefgh1"))
        assertNotNull(AccountRules.passwordProblem("short7!"))
        assertNotNull(AccountRules.passwordProblem("x".repeat(AccountRules.MAX_PASSWORD_LENGTH + 1)))
        assertNotNull(AccountRules.passwordProblem("Password123"), "the ones everyone tries first are refused")
        assertNotNull(AccountRules.passwordProblem("johnsmith99", username = "JohnSmith99"))
    }

    @Test
    fun aDisplayNameIsTidiedAndFallsBackOnTheUsername() {
        assertEquals("John Smith", AccountRules.displayName("  John \t Smith ", "john"))
        assertEquals("john", AccountRules.displayName("   ", "john"))
        assertEquals(AccountRules.MAX_DISPLAY_NAME_LENGTH, AccountRules.displayName("x".repeat(500), "john").length)
    }

    @Test
    fun aMapIdIsWhatTheAppsMakeUp() {
        assertTrue(Api.MAP_ID.matches("c478azofztvw"))
        assertTrue(!Api.MAP_ID.matches("../etc/passwd"))
        assertTrue(!Api.MAP_ID.matches("ABC"))
        assertTrue(!Api.MAP_ID.matches(""))
    }

    @Test
    fun messagesSurviveTheJourneyAndTolerateWhatTheyDoNotKnow() {
        val owner = UserRef("u1", "john", "John")
        val entry = MapEntry(
            id = "c478azofztvw", name = "Rome", revision = 3, updatedAt = 10, owner = owner, role = MapRole.Owner,
            shares = listOf(MapShare(UserRef("u2", "ben", "Ben"), MapRole.Viewer)),
        )
        val envelope = MapEnvelope(entry, JsonObject(mapOf("name" to JsonPrimitive("Rome"))))
        val text = ProtocolJson.encodeToString(MapEnvelope.serializer(), envelope)
        assertTrue("\"role\":\"owner\"" in text && "\"role\":\"viewer\"" in text, text)
        assertEquals(envelope, ProtocolJson.decodeFromString(MapEnvelope.serializer(), text))

        val fromTheFuture = """{"product":"appianway","name":"Home","version":"9.0","api":1,"somethingNew":true}"""
        val info = ProtocolJson.decodeFromString(ServerInfo.serializer(), fromTheFuture)
        assertEquals("Home", info.name)
        assertEquals(false, info.setupNeeded)
        assertEquals(UserRole.Admin, ProtocolJson.decodeFromString(UserInfo.serializer(), """{"id":"1","username":"a","displayName":"A","role":"admin"}""").role)
    }

    @Test
    fun onlyTheOwnerChangesAMap() {
        assertTrue(MapRole.Owner.canEdit)
        assertTrue(!MapRole.Viewer.canEdit)
        assertEquals(listOf(MapRole.Owner, MapRole.Viewer), MapRole.entries.toList())
        assertEquals(MapRole.Viewer, ShareSpec("someone").role)
    }
}