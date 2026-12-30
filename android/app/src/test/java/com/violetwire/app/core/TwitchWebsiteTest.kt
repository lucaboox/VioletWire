package com.violetwire.app.core

import com.violetwire.app.ui.compactPoints
import org.junit.Assert.*
import org.junit.Test

class TwitchWebsiteTest {
    @Test fun loginIsRestrictedToTrustedHttpsOrigins() {
        assertTrue(twitchLoginUrlAllowed("https://www.twitch.tv/login"))
        assertTrue(twitchLoginUrlAllowed("https://accounts.google.com/o/oauth2/auth"))
        assertFalse(twitchLoginUrlAllowed("https://twitch.tv.example.org/"))
        assertFalse(twitchLoginUrlAllowed("https://evil.test@twitch.tv/"))
        assertFalse(twitchLoginUrlAllowed("http://www.twitch.tv/login"))
    }

    @Test fun onlyAPlainAuthTokenIsTaken() {
        val token = "abcdefghijklmnopqrstuvwxyz0123"
        assertEquals(token, websiteToken("login=viewer; auth-token=$token; x=1"))
        assertNull(websiteToken("other-auth-token=$token"))
        assertNull(websiteToken("auth-token=short"))
        assertNull(websiteToken("auth-token=$token%0d%0a"))
        assertNull(websiteToken(null))
    }

    @Test fun balancesAreShort() {
        assertEquals("950", compactPoints(950))
        assertEquals("48.3K", compactPoints(48_251))
        assertEquals("1M", compactPoints(999_950))
    }

    @Test fun readsTheCoresPoints() {
        val raw = """{"points":{"channel_id":"1","broadcast_id":null,"name":null,"enabled":true,"balance":1500,"claim_id":"c",
            "rewards":[{"id":"a","title":"Hydrate","cost":500,"prompt":null,"image":null,"color":16391890,"needs_text":true,
            "subscribers_only":false,"reason":"Paused"}]},"viewer":42,"refused_claim":null}"""
        val fresh = VioletWireCore.json.decodeFromString<RefreshedPoints>(raw)
        assertEquals(1500L, fresh.points.balance)
        assertEquals("c", fresh.points.claimId)
        assertEquals("Paused", fresh.points.rewards.single().reason)
        assertTrue(fresh.points.rewards.single().needsText)
        assertEquals(0xFA1ED2, fresh.points.rewards.single().color)
    }
}
