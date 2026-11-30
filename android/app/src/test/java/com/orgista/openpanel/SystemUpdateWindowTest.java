package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class SystemUpdateWindowTest {
    @Test
    public void deviceOwnerPolicyStartsAtTwoAmLocalTime() {
        assertEquals(120, KioskLock.UPDATE_WINDOW_START_MINUTE);
    }

    @Test
    public void deviceOwnerPolicyEndsAtFiveAmLocalTime() {
        assertEquals(300, KioskLock.UPDATE_WINDOW_END_MINUTE);
    }
}
