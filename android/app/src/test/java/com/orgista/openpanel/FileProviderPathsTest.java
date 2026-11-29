package com.orgista.openpanel;

import static org.junit.Assert.*;

import java.io.File;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

public class FileProviderPathsTest {
    @Test public void onlyExposesTheWebViewCameraPicturesDirectory() throws Exception {
        Element paths = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(new File("src/main/res/xml/file_paths.xml")).getDocumentElement();
        assertEquals("paths", paths.getTagName());
        NodeList children = paths.getChildNodes();
        int entries = 0;
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (!(node instanceof Element)) continue;
            Element entry = (Element) node;
            assertEquals("external-files-path", entry.getTagName());
            assertEquals("camera_pictures", entry.getAttribute("name"));
            assertEquals("Pictures/", entry.getAttribute("path"));
            entries++;
        }
        assertEquals(1, entries);
    }
}
