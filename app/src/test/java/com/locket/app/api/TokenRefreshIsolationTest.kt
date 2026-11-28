package com.locket.app.api

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

class TokenRefreshIsolationTest {
    @Test fun queuedRefreshCannotUseTheReplacementAccount() = runBlocking {
        val authLock = Mutex(locked = true)
        var owner = "fixture-old"
        var id = "fixture-old-token"
        val api = LocketApiClient(getToken = { id }, getUid = { owner },
            getRefreshToken = { error("A queued request must not access replacement credentials") },
            isTokenStale = { true }, tokenRefreshLock = authLock)
        val old = async(start = CoroutineStart.UNDISPATCHED) { api.ensureFreshToken() }
        owner = "fixture-new"
        id = "fixture-new-token"
        authLock.unlock()
        assertFalse(old.await())
    }

    @Test fun sameOwnerCanReuseTokenAlreadyRefreshedByAnotherCaller() = runBlocking {
        val api = LocketApiClient(getToken = { "fixture-fresh-token" }, getUid = { "fixture-owner" },
            getRefreshToken = { error("A second HTTP refresh is unnecessary") })
        assertTrue(api.refreshIdToken(rejectedToken = "fixture-rejected-token"))
    }
}
