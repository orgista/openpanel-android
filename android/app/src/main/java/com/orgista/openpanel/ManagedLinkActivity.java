package com.orgista.openpanel;

import android.content.Intent;

public final class ManagedLinkActivity extends SafeBrowserActivity {
    @Override protected boolean managedLink() { return true; }

    private volatile String initial;
    private volatile boolean checked;

    private String approvedUrl() {
        if (checked) return initial;
        String url = getIntent() != null ? getIntent().getDataString() : null;
        initial = url != null && (ManagedSettingsFile.containsLink(this, url) || LocalLinks.contains(LocalLinks.load(this), url)) ? url : null;
        checked = true;
        return initial;
    }

    // The approved-link check can read the managed settings file, so it runs off the main thread.
    @Override protected void loadIntent(Intent intent) {
        new Thread(() -> {
            approvedUrl();
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) super.loadIntent(intent);
            });
        }, "ManagedLinkCheck").start();
    }

    @Override protected boolean isAllowed(String url) {
        return ManagedLinkPolicy.isAllowed(approvedUrl(), url);
    }

    @Override protected String initialUrl(String requested) {
        String approved = approvedUrl();
        if (approved == null || !ManagedLinkPolicy.isAllowed(approved, approved)) {
            finish();
            return "about:blank";
        }
        return requested != null && isAllowed(requested) ? requested : approved;
    }
}
