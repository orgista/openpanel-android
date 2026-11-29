package com.orgista.openpanel;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.Set;

/** Navigation and admin access decisions. */
final class BridgeAccessPolicy {
    enum Navigation { APP, SAFE_BROWSER, BLOCK }

    private BridgeAccessPolicy() {}

    /**
     * The panel WebView only ever shows OpenPanel's own origin. Kiddle links go
     * to the Safe Browser; everything else is dropped instead of being handed
     * to whatever browser Android would pick.
     */
    static Navigation navigation(String appUrl, String url) {
        URI target = parse(url);
        URI app = parse(appUrl);
        if (target == null || app == null) return Navigation.BLOCK;
        String scheme = target.getScheme();
        if ("blob".equalsIgnoreCase(scheme)) {
            return sameOrigin(app, parse(target.getRawSchemeSpecificPart()))
                ? Navigation.APP : Navigation.BLOCK;
        }
        if (sameOrigin(app, target)) return Navigation.APP;
        if (SafeBrowserPolicy.isAllowed(url)) return Navigation.SAFE_BROWSER;
        return Navigation.BLOCK;
    }

    private static boolean sameOrigin(URI app, URI target) {
        if (target == null || target.getScheme() == null || target.getHost() == null) return false;
        return app.getScheme().equalsIgnoreCase(target.getScheme())
            && app.getHost().equalsIgnoreCase(target.getHost())
            && port(app) == port(target);
    }

    private static int port(URI uri) {
        if (uri.getPort() != -1) return uri.getPort();
        return "http".equalsIgnoreCase(uri.getScheme()) ? 80 : 443;
    }

    private static URI parse(String url) {
        if (url == null) return null;
        try {
            URI uri = new URI(url);
            return uri.getScheme() == null ? null : uri;
        } catch (URISyntaxException error) {
            return null;
        }
    }

    /** Settings, installers, browsers and other launchers leave the kiosk, so only an admin opens them. */
    static boolean mayLaunch(String packageName, String self, Set<String> restricted, boolean admin) {
        return admin || Objects.equals(packageName, self) || !restricted.contains(packageName);
    }

    static boolean constantTimeEquals(String expected, String provided) {
        if (expected == null || provided == null) return false;
        if (expected.length() != provided.length()) return false;
        int diff = 0;
        for (int i = 0; i < expected.length(); i++) {
            diff |= expected.charAt(i) ^ provided.charAt(i);
        }
        return diff == 0;
    }
}
