package com.orgista.openpanel;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

/** Android's Wi-Fi panel and the Bluetooth on/off request, shared by the plugin and native screens. Never PIN-gated. */
final class WifiController {
    private WifiController() {}

    static void openWifiPanel(Activity activity) {
        Intent intent;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            intent = new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY);
        } else {
            intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
        }
        DeviceGrants.unpinIfPinned(activity);
        activity.startActivity(intent);
    }

    static void toggleBluetooth(Activity activity, boolean enabled) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && ContextCompat.checkSelfPermission(activity, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException("Bluetooth permission is required");
        }
        String action = enabled ? BluetoothAdapter.ACTION_REQUEST_ENABLE : "android.bluetooth.adapter.action.REQUEST_DISABLE";
        DeviceGrants.unpinIfPinned(activity);
        try {
            activity.startActivity(new Intent(action));
        } catch (RuntimeException error) {
            activity.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        }
    }
}
