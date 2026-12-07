package com.ivanmalison.akuvoxwear.bridge;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DoorUnlockerTest {
    @Test
    public void createArmedStateSetsInitialScheduleAndSanitizesInputs() {
        long now = 1_700_000_000_000L;
        ReminderPinManager.ReminderState state = ReminderPinManager.createArmedState("  Bring scooter in  ", 10, now);

        assertEquals("Bring scooter in", state.title());
        assertEquals(now, state.createdAt());
        assertEquals(now + 10 * 60_000L, state.escalateAt());
        assertFalse(state.escalated());
        assertEquals(10, state.nagMinutes());

        ReminderPinManager.ReminderState fallback = ReminderPinManager.createArmedState("   ", 0, now);
        assertEquals(UnlockSettings.DEFAULT_PIN_TITLE, fallback.title());
        assertEquals(UnlockSettings.DEFAULT_PIN_INTERVAL_MINUTES, fallback.nagMinutes());
        assertEquals(now + UnlockSettings.DEFAULT_PIN_INTERVAL_MINUTES * 60_000L, fallback.escalateAt());
    }

    @Test
    public void escalateAndSnoozeUpdateScheduleAndEscalatedFlag() {
        long created = 1_700_000_000_000L;
        ReminderPinManager.ReminderState armed = ReminderPinManager.createArmedState("Lock bike", 10, created);

        long escalatedAt = created + 10 * 60_000L;
        ReminderPinManager.ReminderState escalated = ReminderPinManager.escalateState(armed, escalatedAt);
        assertTrue(escalated.escalated());
        assertEquals(created, escalated.createdAt());
        assertEquals(escalatedAt + 10 * 60_000L, escalated.escalateAt());
        assertEquals(10, escalated.nagMinutes());

        long snoozedAt = escalatedAt + 60_000L;
        ReminderPinManager.ReminderState snoozed = ReminderPinManager.snoozeState(escalated, 5, snoozedAt);
        assertFalse(snoozed.escalated());
        assertEquals(created, snoozed.createdAt());
        assertEquals(snoozedAt + 5 * 60_000L, snoozed.escalateAt());
        assertEquals(10, snoozed.nagMinutes());
    }

    @Test
    public void resultMessagesReportDoorAndReminderIndependently() {
        ReminderPinManager.ArmResult armed = new ReminderPinManager.ArmResult(true, null);
        ReminderPinManager.ArmResult disabled = new ReminderPinManager.ArmResult(
                false, ReminderPinManager.REASON_NOTIFICATIONS_DISABLED);
        ReminderPinManager.ArmResult failed = new ReminderPinManager.ArmResult(false, null);

        assertEquals("Door opened", DoorUnlocker.resultMessage(true, "Door opened", null));
        assertEquals("Door opened, reminder set", DoorUnlocker.resultMessage(true, "Door opened", armed));
        assertEquals(
                "Door opened; turn on SmartPlus Wear notifications",
                DoorUnlocker.resultMessage(true, "Door opened", disabled)
        );
        assertEquals("Door opened, reminder not set", DoorUnlocker.resultMessage(true, "Door opened", failed));
        assertEquals(
                "SmartPlus timed out; reminder set",
                DoorUnlocker.resultMessage(false, "SmartPlus timed out", armed)
        );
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
