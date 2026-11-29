package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class TimeGuardReceiverTest {
    @Test
    public void keyguardAndScreenOffRequireRetryInsteadOfBringingAppForward() {
        assertTrue(TimeGuardReceiver.shouldRearmAlarm(true, true));
        assertTrue(TimeGuardReceiver.shouldRearmAlarm(false, true));
        assertTrue(TimeGuardReceiver.shouldRearmAlarm(false, false));
        assertFalse(TimeGuardReceiver.shouldRearmAlarm(true, false));
    }

    @Test
    public void liveBudgetCountSuppressesOnlyTheBudgetAlarm() {
        assertTrue(TimeGuardReceiver.shouldIgnoreAlarm(true, true));
        assertFalse(TimeGuardReceiver.shouldIgnoreAlarm(true, false));
        assertFalse(TimeGuardReceiver.shouldIgnoreAlarm(false, true));
        assertFalse(TimeGuardReceiver.shouldIgnoreAlarm(false, false));
    }

    @Test
    public void retryIsOneMinuteAfterDeliveryEvenAfterWallClockChanges() {
        assertEquals(160_000, TimeGuardReceiver.retryAt(100_000));
        assertEquals(3_760_000, TimeGuardReceiver.retryAt(3_700_000));
        assertEquals(60_000, TimeGuardReceiver.retryAt(0));
    }
}
