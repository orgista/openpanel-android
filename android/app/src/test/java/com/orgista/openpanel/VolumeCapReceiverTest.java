package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import android.media.AudioManager;
import org.junit.Test;

public class VolumeCapReceiverTest {
    @Test
    public void receiverEnforcesOnlyTheMediaStream() {
        assertTrue(AppStartup.isMediaVolumeStream(AudioManager.STREAM_MUSIC));
        assertFalse(AppStartup.isMediaVolumeStream(AudioManager.STREAM_ALARM));
        assertFalse(AppStartup.isMediaVolumeStream(AudioManager.STREAM_RING));
        assertFalse(AppStartup.isMediaVolumeStream(AudioManager.STREAM_VOICE_CALL));
        assertFalse(AppStartup.isMediaVolumeStream(-1));
    }

    @Test
    public void capLowersOnlyLevelsAboveItAndPreservesMute() {
        assertEquals(3, KioskVolumePolicy.enforcedVolume(false, 4, 3));
        assertEquals(3, KioskVolumePolicy.enforcedVolume(false, 3, 3));
        assertEquals(2, KioskVolumePolicy.enforcedVolume(false, 2, 3));
        assertEquals(0, KioskVolumePolicy.enforcedVolume(false, 0, 3));
    }

    @Test
    public void capAllowsMuteAndLoweringWhileBlockingRaisesAtOrAboveIt() {
        assertTrue(KioskVolumePolicy.shouldConsumeKey(false, true, 24, 4, 3));
        assertTrue(KioskVolumePolicy.shouldConsumeKey(false, true, 24, 3, 3));
        assertFalse(KioskVolumePolicy.shouldConsumeKey(false, true, 24, 2, 3));
        assertFalse(KioskVolumePolicy.shouldConsumeKey(false, true, 25, 3, 3));
        assertFalse(KioskVolumePolicy.shouldConsumeKey(false, true, 164, 3, 3));
        assertFalse(KioskVolumePolicy.shouldConsumeKey(false, false, 24, 4, 3));
    }

    @Test
    public void fireFixedVolumeStillRestoresEvenFromMute() {
        assertEquals(4, KioskVolumePolicy.enforcedVolume(true, 0, 4));
        assertEquals(4, KioskVolumePolicy.enforcedVolume(true, 4, 4));
        assertEquals(4, KioskVolumePolicy.enforcedVolume(true, 8, 4));
    }
}
