package com.locket.app.push

import org.junit.Assert.*
import org.junit.Test

class PushRouteTest {
    @Test fun friendRequestDoesNotRequireSender() {
        assertEquals(PushRoute("friend-request"), PushRoute.parse("friend-request", null, null, null))
    }

    @Test fun chatAndMomentUseOriginalAndroidFields() {
        assertEquals(PushRoute("chat-message", "conversation-id"), PushRoute.parse("chat-message", "conversation-id", null, null))
        assertEquals(PushRoute("moment", "moment-id"), PushRoute.parse("moment", null, "moment-id", null))
        assertEquals(PushRoute("moment-reaction", "moment-id"), PushRoute.parse("moment-reaction", null, "moment-id", null))
    }

    @Test fun unknownAndGroupEventsDoNotInventDestinations() {
        assertNull(PushRoute.parse("friendRequest", null, null, null))
        assertNull(PushRoute.parse(null, null, null, null))
        assertNull(PushRoute.parse("moment", null, "moment-id", "group-id"))
        assertEquals(PushRoute("chat-message"), PushRoute.parse("chat-message", "", null, null))
    }
}
