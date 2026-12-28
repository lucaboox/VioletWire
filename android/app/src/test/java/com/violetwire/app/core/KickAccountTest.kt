package com.violetwire.app.core

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class KickAccountTest {
    @Test fun loginIsRestrictedToTrustedHttpsOrigins() {
        assertTrue(kickLoginUrlAllowed("https://id.kick.com/login?redirect=https%3A%2F%2Fkick.com"))
        assertTrue(kickLoginUrlAllowed("https://kick.com/"))
        assertFalse(kickLoginUrlAllowed("https://kick.com.example.org/"))
        assertFalse(kickLoginUrlAllowed("https://evil.test@kick.com/"))
        assertFalse(kickLoginUrlAllowed("https://kick.com:444/"))
        assertFalse(kickLoginUrlAllowed("http://kick.com/"))
    }

    @Test fun distinguishExpiredFromUnavailable() {
        assertEquals("Viewer", kickName(Json.parseToJsonElement("""{"data":{"username":"Viewer"}}""")))
        assertNull(kickName(Json.parseToJsonElement("[]")))
        assertTrue(runCatching { kickName(Json.parseToJsonElement("{}")) }.isFailure)
        assertTrue(runCatching { kickFollowPage(Json.parseToJsonElement("{}")) }.isFailure)
    }

    @Test fun liveFollowsHaveStableIdsImagesAndCursor() {
        val (items, cursor) = kickFollowPage(Json.parseToJsonElement("""{"channels":[
            {"channel_slug":"Some-One","user_username":"SomeOne","channel_id":17,"user_id":42,
             "is_live":true,"profile_pic":"https://evil.example/x","category":{"name":"Music"}},
            {"slug":"some-one","isLive":true},{"slug":"bad/name","is_live":true},
            {"slug":"quiet","is_live":false},{"slug":"second","isLive":true,"thumbnail":{"src":"https://files.kick.com/t.jpg"}}
        ],"next_cursor":22}"""))
        assertEquals("22", cursor)
        assertEquals(2, items.size)
        assertEquals("42", items.first().id)
        assertEquals("some-one", items.first().login)
        assertEquals("Music", items.first().gameName)
        assertNull(items.first().profileImageUrl)
        assertEquals("https://web.kick.com/api/v1/channels/17/thumbnail.jpeg?height=720", items.first().thumbnailUrl)
        assertEquals("https://files.kick.com/t.jpg", items.last().thumbnailUrl)
    }

    @Test fun onlyNativeEmotesUseKickMessageSyntax() {
        val emotes = mapOf("Wave" to "https://files.kick.com/emotes/17/fullsize", "Smile" to "https://example.org/x")
        assertEquals("Hi  [emote:17:Wave] Smile", kickContent("Hi  Wave Smile", emotes))
    }
}
