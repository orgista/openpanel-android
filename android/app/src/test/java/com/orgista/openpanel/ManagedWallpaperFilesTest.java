package com.orgista.openpanel;

import java.io.File;
import java.nio.file.Files;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class ManagedWallpaperFilesTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void listsOnlyReadableImagesInTheManagedFolderAndTracksReplacement() throws Exception {
        File folder = temporary.newFolder("managed");
        File image = new File(folder, "winter-1.jpg");
        Files.write(image.toPath(), new byte[] { 1 });
        Files.write(new File(folder, "a.png").toPath(), new byte[] { 2 });
        Files.write(new File(folder, "openpanel-managed.json").toPath(), new byte[] { 3 });
        new File(folder, "directory.webp").mkdir();
        Map<String, String> files = ManagedWallpaperFiles.read(folder);
        assertEquals(2, files.size());
        assertTrue(files.containsKey("winter-1.jpg"));
        Files.write(image.toPath(), new byte[] { 1, 2 });
        assertNotEquals(files.get("winter-1.jpg"), ManagedWallpaperFiles.read(folder).get("winter-1.jpg"));
        assertTrue(image.delete());
        assertFalse(ManagedWallpaperFiles.read(folder).containsKey("winter-1.jpg"));
        assertTrue(ManagedWallpaperFiles.read(new File(folder, "missing")).isEmpty());
    }

    @Test public void refusesPathsAndSymlinksOutsideTheFolder() throws Exception {
        for (String name : new String[] { "../x.jpg", "a/b.png", "x.svg", "a.JPG" }) {
            assertFalse(name, ManagedWallpaperFiles.validName(name));
        }
        for (String name : new String[] { "winter-1.jpg", "a.jpeg", "a.png", "a.webp", "a_b.jpg" }) {
            assertTrue(name, ManagedWallpaperFiles.validName(name));
        }
        File folder = temporary.newFolder("managed");
        File outside = temporary.newFile("outside.jpg");
        Files.createSymbolicLink(new File(folder, "link.jpg").toPath(), outside.toPath());
        assertTrue(ManagedWallpaperFiles.read(folder).isEmpty());
    }
}
