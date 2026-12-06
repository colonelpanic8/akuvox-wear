package com.ivanmalison.akuvoxwear.bridge;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DoorUnlockerTest {
    @Test
    public void executeWithRetrySucceedsWithoutRetrying() {
        AtomicInteger calls = new AtomicInteger();
        DoorUnlocker.PinResult result = DoorUnlocker.executeWithRetry(2, 0, () -> {
            calls.incrementAndGet();
            return new DoorUnlocker.PinResult(true, null);
        });

        assertTrue(result.armed());
        assertNull(result.reasonCode());
        assertEquals(1, calls.get());
    }

    @Test
    public void executeWithRetryRetriesTransientNullThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        DoorUnlocker.PinResult result = DoorUnlocker.executeWithRetry(2, 0, () -> {
            if (calls.incrementAndGet() == 1) {
                return null;
            }
            return new DoorUnlocker.PinResult(true, null);
        });

        assertTrue(result.armed());
        assertEquals(2, calls.get());
    }

    @Test
    public void executeWithRetryRetriesTransientExceptionThenSucceeds() {
        AtomicInteger calls = new AtomicInteger();
        DoorUnlocker.PinResult result = DoorUnlocker.executeWithRetry(2, 0, () -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("cold-start provider died");
            }
            return new DoorUnlocker.PinResult(true, null);
        });

        assertTrue(result.armed());
        assertEquals(2, calls.get());
    }

    @Test
    public void executeWithRetryDoesNotRetryDeterministicRefusal() {
        AtomicInteger calls = new AtomicInteger();
        DoorUnlocker.PinResult result = DoorUnlocker.executeWithRetry(2, 0, () -> {
            calls.incrementAndGet();
            return new DoorUnlocker.PinResult(false, DoorUnlocker.REASON_NOTIFICATIONS_DISABLED);
        });

        assertFalse(result.armed());
        assertEquals(DoorUnlocker.REASON_NOTIFICATIONS_DISABLED, result.reasonCode());
        assertEquals(1, calls.get());
    }

    @Test
    public void executeWithRetryReturnsFailureAfterExhaustingAttempts() {
        AtomicInteger calls = new AtomicInteger();
        DoorUnlocker.PinResult result = DoorUnlocker.executeWithRetry(2, 0, () -> {
            calls.incrementAndGet();
            return null;
        });

        assertFalse(result.armed());
        assertNull(result.reasonCode());
        assertEquals(2, calls.get());
    }

    @Test
    public void pinMessagesDistinguishKnownFailureReasons() {
        assertEquals("Door opened, reminder set",
                DoorUnlocker.pinMessage(new DoorUnlocker.PinResult(true, null)));
        assertEquals("Door opened; turn on Mova notifications",
                DoorUnlocker.pinMessage(new DoorUnlocker.PinResult(false, DoorUnlocker.REASON_NOTIFICATIONS_DISABLED)));
        assertEquals("Door opened; Mova not available",
                DoorUnlocker.pinMessage(new DoorUnlocker.PinResult(false, DoorUnlocker.REASON_MOVA_UNAVAILABLE)));
        assertEquals("Door opened; check reminder settings",
                DoorUnlocker.pinMessage(new DoorUnlocker.PinResult(false, DoorUnlocker.REASON_INVALID_ARGUMENTS)));
        assertEquals("Door opened, reminder not set",
                DoorUnlocker.pinMessage(new DoorUnlocker.PinResult(false, null)));
    }

    @Test
    public void testPinMessagesDistinguishKnownFailureReasons() {
        assertEquals("Reminder set in Mova",
                DoorUnlocker.testPinMessage(new DoorUnlocker.PinResult(true, null)));
        assertEquals("Turn on Mova notifications and pin channels",
                DoorUnlocker.testPinMessage(new DoorUnlocker.PinResult(false, DoorUnlocker.REASON_NOTIFICATIONS_DISABLED)));
        assertEquals("Mova is not installed or not reachable",
                DoorUnlocker.testPinMessage(new DoorUnlocker.PinResult(false, DoorUnlocker.REASON_MOVA_UNAVAILABLE)));
    }

    @Test
    public void unlockSettingsRespectsDefaultAndExplicitChoices() {
        UnlockSettings pinDefault = new UnlockSettings(true, "Bring scooter in", 10);
        assertTrue(pinDefault.armPin(UnlockSettings.PIN_CHOICE_DEFAULT));
        assertTrue(pinDefault.armPin(UnlockSettings.PIN_CHOICE_PIN));
        assertFalse(pinDefault.armPin(UnlockSettings.PIN_CHOICE_NO_PIN));

        UnlockSettings noPinDefault = new UnlockSettings(false, "Bring scooter in", 10);
        assertFalse(noPinDefault.armPin(UnlockSettings.PIN_CHOICE_DEFAULT));
        assertTrue(noPinDefault.armPin(UnlockSettings.PIN_CHOICE_PIN));
        assertFalse(noPinDefault.armPin(UnlockSettings.PIN_CHOICE_NO_PIN));

        assertTrue(UnlockSettings.isPinChoice("default"));
        assertTrue(UnlockSettings.isPinChoice("true"));
        assertTrue(UnlockSettings.isPinChoice("false"));
        assertFalse(UnlockSettings.isPinChoice("maybe"));
    }
}
