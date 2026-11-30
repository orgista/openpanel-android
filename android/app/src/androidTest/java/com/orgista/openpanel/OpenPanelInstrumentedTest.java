package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.InputStream;
import java.util.Map;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class OpenPanelInstrumentedTest {
    @Test
    public void persistedManagedVolumeIsEffectiveBeforeConfigApplication() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences preferences = context.getSharedPreferences("openpanel.kiosk", Context.MODE_PRIVATE);
        Map<String, ?> original = preferences.getAll();
        try {
            assertTrue(preferences.edit().putBoolean("volumeLimitEnabled", true)
                .putInt("volumeLimitPercent", 20).putInt("managedVolumeLimitPercent", 10).commit());
            assertTrue(KioskState.isEffectiveVolumeLimitEnabled(context));
            assertEquals(10, KioskState.getEffectiveVolumeLimitPercent(context));
            assertEquals(10, KioskVolumePolicy.getEffectivePercent(context));
            assertTrue(KioskState.setManagedVolumeLimit(context, false, null));
            assertEquals(0, preferences.getInt("managedVolumeLimitPercent", -1));
            assertFalse(KioskState.isEffectiveVolumeLimitEnabled(context));
            assertTrue(KioskState.setManagedVolumeLimit(context, null, null));
            assertFalse(preferences.contains("managedVolumeLimitPercent"));
            assertTrue(KioskState.isEffectiveVolumeLimitEnabled(context));
            assertEquals(20, KioskState.getEffectiveVolumeLimitPercent(context));
            assertEquals(20, KioskState.getVolumeLimitPercent(context));
            KioskState.setVolumeLimitEnabled(context, false);
            assertTrue(KioskState.setManagedVolumeLimit(context, true, 10));
            assertEquals(10, KioskState.getEffectiveVolumeLimitPercent(context));
            assertTrue(KioskState.setManagedVolumeLimit(context, null, null));
            assertFalse(KioskState.isEffectiveVolumeLimitEnabled(context));
            assertEquals(20, KioskState.getVolumeLimitPercent(context));
        } finally {
            SharedPreferences.Editor editor = preferences.edit();
            for (String key : new String[] { "volumeLimitEnabled", "volumeLimitPercent", "managedVolumeLimitPercent" }) {
                Object value = original.get(key);
                if (value == null) editor.remove(key);
                else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
                else editor.putInt(key, (Integer) value);
            }
            assertTrue(editor.commit());
        }
    }

    @Test
    public void dynamicallyNamedNotificationTonesRemainReadable() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        for (NotificationSounds.Tone tone : NotificationSounds.TONES) {
            assertTrue(tone.id, NotificationSounds.resourceId(context, tone) != 0);
            try (android.content.res.AssetFileDescriptor sound = NotificationSounds.open(context, tone)) {
                assertTrue(tone.id, sound.getLength() > 0);
            }
        }
    }

    @Test
    public void applicationIdMatchesCurrentBuildVariant() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.orgista.openpanel.debug", appContext.getPackageName());
    }

    @Test
    public void nativeWallpapersArePackagedAndNoWebBundleShips() throws Exception {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (InputStream wallpaper = appContext.getAssets().open("wallpapers/aurora.jpg");
             InputStream thumbnail = appContext.getAssets().open("wallpapers/aurora.thumb.jpg")) {
            assertTrue(wallpaper.available() > 0);
            assertTrue(thumbnail.available() > 0);
        }
        String[] web = appContext.getAssets().list("public");
        assertTrue("The web bundle must not ship", web == null || web.length == 0);
    }

    @Test
    public void tvLauncherAndBannerArePackaged() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent leanbackIntent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setPackage(appContext.getPackageName());
        ResolveInfo leanbackActivity = appContext.getPackageManager().resolveActivity(leanbackIntent, 0);

        assertNotNull(leanbackActivity);
        assertTrue(appContext.getApplicationInfo().banner != 0);
    }

    @Test
    public void youtubeFeedParserWorksWithAndroidXmlProvider() {
        String channelId = "UCfPyVJEBD7Di1YYjTdS2v8g";
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<feed xmlns=\"http://www.w3.org/2005/Atom\""
                + " xmlns:yt=\"http://www.youtube.com/xml/schemas/2015\""
                + " xmlns:media=\"http://search.yahoo.com/mrss/\">"
                + "<yt:channelId>fPyVJEBD7Di1YYjTdS2v8g</yt:channelId>"
                + "<title>Homeschool Pop</title>"
                + "<entry><yt:videoId>Rf71QRZtVME</yt:videoId>"
                + "<yt:channelId>" + channelId + "</yt:channelId>"
                + "<title>School Supplies in Spanish for Kids</title>"
                + "<published>2026-07-21T14:01:06+00:00</published>"
                + "<media:thumbnail url=\"https://i3.ytimg.com/vi/Rf71QRZtVME/hqdefault.jpg\"/>"
                + "</entry></feed>";

        YouTubeChannelFeedParser.ParsedFeed feed =
                YouTubeChannelFeedParser.parse(xml, channelId);

        assertEquals("Homeschool Pop", feed.channelTitle);
        assertEquals(1, feed.videos.size());
        assertEquals("Rf71QRZtVME", feed.videos.get(0).videoId);
    }

}
