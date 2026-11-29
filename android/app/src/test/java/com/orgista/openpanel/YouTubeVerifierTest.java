package com.orgista.openpanel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import okhttp3.Request;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** The verifier the plugin and native Admin/onboarding now share: status codes map to the same errors. */
public class YouTubeVerifierTest {
    private MockWebServer server;

    @Before public void start() throws Exception { server = new MockWebServer(); server.start(); }
    @After public void stop() throws Exception { server.shutdown(); }

    private String url() { return server.url("/@example").toString(); }

    private String failureCode(int status) {
        server.enqueue(new MockResponse().setResponseCode(status).setBody("<html></html>"));
        YouTubeVerifier.YouTubeVerificationException error = assertThrows(
            YouTubeVerifier.YouTubeVerificationException.class, () -> YouTubeVerifier.verifyAtUrl(url()));
        return error.code;
    }

    @Test public void notFoundIsReportedAsUnknownChannel() { assertEquals("YOUTUBE_CHANNEL_NOT_FOUND", failureCode(404)); }
    @Test public void rateLimitIsReportedSeparately() { assertEquals("YOUTUBE_CHANNEL_RATE_LIMITED", failureCode(429)); }
    @Test public void otherFailuresAreLookupFailures() {
        assertEquals("YOUTUBE_CHANNEL_LOOKUP_FAILED", failureCode(500));
        assertEquals("YOUTUBE_CHANNEL_LOOKUP_FAILED", failureCode(403));
    }

    @Test public void verifiedPageResolvesTheChannel() throws Exception {
        server.enqueue(new MockResponse().setBody("<html><head>"
            + "<link rel=\"canonical\" href=\"https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw\">"
            + "<meta property=\"og:title\" content=\"Google for Developers\">"
            + "</head><body>https://www.youtube.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw</body></html>"));
        YouTubeChannelResolver.ResolvedChannel channel = YouTubeVerifier.verifyAtUrl(url());
        assertEquals("UC_x5XG1OV2P6uZZ5FSM9Ttw", channel.channelId);
        RecordedRequest request = server.takeRequest();
        assertEquals("GET", request.getMethod());
        assertEquals("text/html,application/xhtml+xml", request.getHeader("Accept"));
        assertEquals("identity", request.getHeader("Accept-Encoding"));
        assertEquals("en-US,en;q=0.9", request.getHeader("Accept-Language"));
    }

    @Test public void pageWithoutChannelIdentityIsRejected() {
        server.enqueue(new MockResponse().setBody("<html>Channel unavailable</html>"));
        assertThrows(IllegalArgumentException.class, () -> YouTubeVerifier.verifyAtUrl(url()));
    }

    @Test public void readStreamKeepsLineBreaks() throws Exception {
        assertEquals("a\nb\n", YouTubeVerifier.readStream(new ByteArrayInputStream("a\nb".getBytes(StandardCharsets.UTF_8))));
        assertEquals("", YouTubeVerifier.readStream(null));
    }

    @Test public void readStreamRefusesOversizedPages() {
        StringBuilder page = new StringBuilder();
        String line = "x".repeat(999) + "\n";
        while (page.length() <= 2_000_000) page.append(line);
        assertThrows(IllegalArgumentException.class, () -> YouTubeVerifier.readStream(
            new ByteArrayInputStream(page.toString().getBytes(StandardCharsets.UTF_8))));
    }

    @Test public void requestsCarryTheWebUserAgent() {
        Request request = YouTubeVerifier.getRequest("https://www.youtube.com/@example", "application/atom+xml").build();
        assertEquals("GET", request.method());
        assertEquals("application/atom+xml", request.header("Accept"));
        assertEquals(YouTubeVerifier.webUserAgent(), request.header("User-Agent"));
    }
}
