package com.orgista.openpanel;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;

final class ManagedWallpaperFiles {
    private ManagedWallpaperFiles() {}

    static boolean validName(String name) {
        return name.matches("^[\\w.-]+\\.(jpe?g|png|webp)$");
    }

    static Map<String, String> read(File folder) {
        Map<String, String> images = new TreeMap<>();
        File[] files = folder.listFiles();
        if (files == null) return images;
        for (File file : files) {
            if (!validName(file.getName()) || !file.isFile() || !file.canRead()) continue;
            try {
                if (!folder.getCanonicalFile().equals(file.getCanonicalFile().getParentFile())) continue;
                images.put(file.getName(), file.lastModified() + "-" + file.length());
            } catch (IOException | SecurityException ignored) {
            }
        }
        return images;
    }
}
