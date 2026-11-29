package com.orgista.openpanel;

import android.content.Intent;
import android.os.Build;
import android.os.ext.SdkExtensions;
import android.provider.MediaStore;

/** Chooses Android's photo picker when the device has it, so the kiosk never shows the full file browser. */
final class PhotoPicker {
    private PhotoPicker() {}

    /** The system photo picker ships with Android 13, and with SDK extension 2 on Android 11 and 12. */
    static boolean systemPickerAvailable(int sdk, int rExtensionVersion) {
        return sdk >= 33 || (sdk >= 30 && rExtensionVersion >= 2);
    }

    static boolean systemPickerAvailable() {
        int sdk = Build.VERSION.SDK_INT;
        int extension = sdk >= 30 ? SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) : 0;
        return systemPickerAvailable(sdk, extension);
    }

    static Intent photoPicker() {
        return new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*");
    }

    static Intent documentPicker() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
    }
}
