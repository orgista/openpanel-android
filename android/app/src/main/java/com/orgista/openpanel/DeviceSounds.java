package com.orgista.openpanel;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;

/** Notification-sound preview and the volume-limit test tone, shared by the plugin and native Admin. */
final class DeviceSounds {
    private static final String LOG_TAG = "OpenPanel";
    private static final Object PREVIEW_LOCK = new Object();
    private static MediaPlayer previewPlayer;

    private DeviceSounds() {}

    static void playPreview(Context context, NotificationSounds.Tone tone) throws IOException {
        try (AssetFileDescriptor fd = NotificationSounds.open(context, tone)) {
            MediaPlayer player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build());
            player.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            player.setOnCompletionListener(MediaPlayer::release);
            player.setOnErrorListener((m, what, extra) -> { m.release(); return true; });
            player.prepare();
            synchronized (PREVIEW_LOCK) {
                if (previewPlayer != null) {
                    try { previewPlayer.release(); } catch (RuntimeException ignored) { }
                }
                previewPlayer = player;
            }
            player.start();
        }
    }

    /** Native Admin entry point: unknown ids throw, playback failures are only logged. */
    static void preview(Context context, String id) {
        NotificationSounds.Tone tone = NotificationSounds.find(id);
        if (tone == null) throw new IllegalArgumentException("Unknown notification sound");
        try {
            playPreview(context, tone);
        } catch (IOException | RuntimeException error) {
            Log.w(LOG_TAG, "Could not preview notification sound", error);
        }
    }

    static void testVolumeLimit(Context context) {
        KioskVolumePolicy.enforceTarget(context);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
                if (sound == null) {
                    sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
                }
                if (sound != null) {
                    MediaPlayer mp = new MediaPlayer();
                    mp.setAudioStreamType(AudioManager.STREAM_MUSIC);
                    mp.setDataSource(context, sound);
                    mp.setOnCompletionListener(MediaPlayer::release);
                    mp.setOnErrorListener((m, w, e) -> { m.release(); return true; });
                    mp.prepare();
                    mp.start();
                }
            } catch (Exception error) {
                Log.w(LOG_TAG, "Could not play the volume test sound", error);
            }
        });
    }
}
