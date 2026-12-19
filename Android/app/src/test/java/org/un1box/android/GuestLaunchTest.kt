package org.un1box.android

import org.junit.Assert.assertEquals
import org.junit.Test

class GuestLaunchTest {
    @Test fun guestTextIsBoundedByTheAgentWireLimitInUtf8Bytes() {
        assertEquals(false, validGuestText(""))
        assertEquals(true, validGuestText("hello"))
        assertEquals(true, validGuestText("я".repeat(2047)))
        assertEquals(false, validGuestText("я".repeat(2048)))
    }

    @Test fun successfulSpringBoardReplyHasNoError() {
        assertEquals(null, guestLaunchError(2, 0, ""))
    }

    @Test fun explainsCommonSpringBoardRefusals() {
        assertEquals("iOS is locked. Unlock it first.", guestLaunchError(3, 3, ""))
        assertEquals("iOS doesn't have that app any more. Refresh the list.", guestLaunchError(3, 7, ""))
        assertEquals("iOS is still opening another app. Try again.", guestLaunchError(3, 6, ""))
        assertEquals("iOS didn't answer in time. Try again.", guestLaunchError(5, 0, ""))
    }

    @Test fun prefersTheGuestAgentExplanationWhenPresent() {
        assertEquals("iOS didn't open it: Application not found.", guestLaunchError(3, 9, "Application not found\n"))
    }
}
