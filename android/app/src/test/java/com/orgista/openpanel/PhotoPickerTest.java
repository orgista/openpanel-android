package com.orgista.openpanel;

import org.junit.Test;

import static org.junit.Assert.*;

public class PhotoPickerTest {
    @Test public void usesTheSystemPhotoPickerFromAndroid13() {
        assertTrue(PhotoPicker.systemPickerAvailable(33, 0));
        assertTrue(PhotoPicker.systemPickerAvailable(36, 0));
    }

    @Test public void usesItOnAndroid11And12OnlyWithTheSdkExtension() {
        assertTrue(PhotoPicker.systemPickerAvailable(30, 2));
        assertTrue(PhotoPicker.systemPickerAvailable(32, 3));
        assertFalse(PhotoPicker.systemPickerAvailable(31, 1));
    }

    @Test public void fallsBackToTheDocumentPickerOnOlderAndroid() {
        assertFalse(PhotoPicker.systemPickerAvailable(29, 0));
        assertFalse(PhotoPicker.systemPickerAvailable(24, 5));
    }
}
