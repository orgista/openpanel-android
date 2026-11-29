package com.orgista.openpanel.e2e;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

@RunWith(AndroidJUnit4.class)
public class TimeLimitTest extends E2eTest {
    @Test
    public void downtimeLocksAndAdminCanEndToday() throws Exception {
        home();
        openAdmin();
        tap("Time Limits");
        tap("Downtime");
        Calendar start = Calendar.getInstance();
        start.set(Calendar.MINUTE, (start.get(Calendar.MINUTE) / 15) * 15);
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.MINUTE, 30);
        selectTime("Downtime end", end);
        selectTime("Downtime start", start);
        closeSettings();
        require("Bedtime");
        if (NATIVE) assertNative("Bedtime");
        tap("Admin");
        require("Enter Admin PIN");
        pin("4523");
        tap("End lock for today");
        home();
        openAdmin();
        tap("Time Limits");
        tap("Downtime");
        assertEquals("Weekday limit must be Off", "Off", pickerValue("Weekdays"));
        assertEquals("Weekend limit must be Off", "Off", pickerValue("Weekends"));
        assertTrue("Downtime still enabled", gone(3_000, pickerTrigger("Downtime start")));
        closeSettings();
        home();
    }

    @Test
    public void dailyAndEarnedLimitsUseInAppPickers() {
        home();
        openAdmin();
        tap("Time Limits");
        selectField("Weekdays", "30 min");
        selectField("Weekends", "1 h");
        selectField("Daily earned cap", "15 min");
        assertEquals("30 min", pickerValue("Weekdays"));
        assertEquals("1 h", pickerValue("Weekends"));
        assertEquals("15 min", pickerValue("Daily earned cap"));
        closeSettings();
        home();
    }

    private void selectTime(String label, Calendar time) {
        SimpleDateFormat format = new SimpleDateFormat("h:mm a", Locale.US);
        String expected = format.format(time.getTime());
        selectField(label, expected);
        assertEquals("Wrong time selected for " + label, expected, pickerValue(label));
    }
}
