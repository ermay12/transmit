package app.transmit.notify

import app.transmit.transport.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Notifications from SMS mode never act in RCS mode, nor the other way, even across a restart. */
class PostedUnderTest {
    @Test
    fun smsNotificationsGoWhenTheProcessStartsOutsideSmsMode() {
        // The role went (Android ended the process); the next start is Connect Google Messages or RCS mode.
        assertTrue(PostedUnder.mustClear(TransportMode.SMS.name, TransportMode.RCS))
        // And RCS mode's go when it starts in SMS mode.
        assertTrue(PostedUnder.mustClear(TransportMode.RCS.name, TransportMode.SMS))
    }

    @Test
    fun theSameTransportKeepsItsNotifications() {
        assertFalse(PostedUnder.mustClear(TransportMode.SMS.name, TransportMode.SMS))
        assertFalse(PostedUnder.mustClear(TransportMode.RCS.name, TransportMode.RCS))
    }

    @Test
    fun beforeSmsModeEveryNotificationWasGoogleMessages() {
        assertEquals(TransportMode.RCS, PostedUnder.read(null))
        assertEquals(TransportMode.RCS, PostedUnder.read("something else"))
        assertFalse(PostedUnder.mustClear(null, TransportMode.RCS))
        assertTrue(PostedUnder.mustClear(null, TransportMode.SMS))
    }

    @Test
    fun anActionFromTheOtherTransportsNotificationIsStale() {
        assertTrue(PostedUnder.stale(TransportMode.SMS.name, TransportMode.RCS))
        assertTrue(PostedUnder.stale(TransportMode.RCS.name, TransportMode.SMS))
        assertFalse(PostedUnder.stale(TransportMode.SMS.name, TransportMode.SMS))
        // An intent that doesn't say (a shortcut, or a notification from before 1.1.0) opens as asked.
        assertFalse(PostedUnder.stale(null, TransportMode.SMS))
    }
}
