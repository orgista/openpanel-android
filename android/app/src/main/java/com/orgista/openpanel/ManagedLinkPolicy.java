package com.orgista.openpanel;

import okhttp3.HttpUrl;

final class ManagedLinkPolicy {
    private ManagedLinkPolicy() {}

    static boolean isAllowed(String initial, String candidate) {
        HttpUrl root = initial == null ? null : HttpUrl.parse(initial);
        HttpUrl next = candidate == null ? null : HttpUrl.parse(candidate);
        if (root == null || next == null || !root.isHttps() || !next.isHttps()
                || !root.username().isEmpty() || !root.password().isEmpty()
                || !next.username().isEmpty() || !next.password().isEmpty()) return false;
        // Same host only (owner 2026-11-15: a docs.google.com link must not reach google.com search); the bare and
        // www. forms count as one host because sites redirect between them.
        return withoutWww(root.host()).equals(withoutWww(next.host()));
    }

    private static String withoutWww(String host) {
        return host.startsWith("www.") ? host.substring(4) : host;
    }
}
