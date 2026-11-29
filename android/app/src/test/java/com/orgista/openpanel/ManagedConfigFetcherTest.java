package com.orgista.openpanel;

import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;
import static org.junit.Assert.*;

public class ManagedConfigFetcherTest {
    // A blocking takeRequest() hung a release build for 16 h (2026-11-25); no test here may wait forever.
    @Rule public final Timeout timeout = Timeout.seconds(30);
    private static final String BODY = "{\"version\":2,\"profile\":\"Lab\"}";
    private static final long HOUR = TimeUnit.HOURS.toMillis(1);
    private MockWebServer server;
    private OkHttpClient client;
    private ManagedConfigFetcher fetcher;
    private final MemoryCache cache = new MemoryCache();
    private long now;

    @Before public void setUp() throws Exception {
        HeldCertificate certificate = new HeldCertificate.Builder().addSubjectAlternativeName("localhost").build();
        HandshakeCertificates serverCertificates = new HandshakeCertificates.Builder().heldCertificate(certificate).build();
        HandshakeCertificates clientCertificates = new HandshakeCertificates.Builder()
            .addTrustedCertificate(certificate.certificate()).build();
        server = new MockWebServer();
        server.useHttps(serverCertificates.sslSocketFactory(), false);
        server.start();
        client = new OkHttpClient.Builder()
            .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager())
            .callTimeout(10, TimeUnit.SECONDS).build();
        fetcher = new ManagedConfigFetcher(client, () -> now);
    }

    @After public void tearDown() throws Exception {
        server.shutdown();
        client.connectionPool().evictAll();
        client.dispatcher().executorService().shutdown();
    }

    @Test public void returnsHttpsBody() throws Exception {
        server.enqueue(new MockResponse().setBody(BODY));
        ManagedConfigFetcher.Result result = read(false);
        assertEquals(BODY, result.contents);
        assertNull(result.error);
        assertEquals("/config.json", takeRequestPath());
    }

    private String takeRequestPath() throws InterruptedException {
        okhttp3.mockwebserver.RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull("server never received the request", request);
        return request.getPath();
    }

    @Test public void rejectsHttpWithoutRequest() {
        ManagedConfigFetcher.Result result = fetcher.read(url().replace("https:", "http:"), true, cache);
        assertNull(result.contents);
        assertEquals("invalid URL", result.error);
        assertEquals(0, server.getRequestCount());
    }

    @Test public void rejects301WithoutFollowingLocation() throws Exception { assertRedirectRejected(301); }
    @Test public void rejects302WithoutFollowingLocation() throws Exception { assertRedirectRejected(302); }

    private void assertRedirectRejected(int status) throws Exception {
        server.enqueue(new MockResponse().setResponseCode(status).addHeader("Location", server.url("/redirected")));
        server.enqueue(new MockResponse().setBody(BODY));
        assertFailure(read(false));
        assertEquals("/config.json", takeRequestPath());
        assertEquals(1, server.getRequestCount());
    }

    @Test public void rejectsOversizedContentLength() {
        server.enqueue(new MockResponse().setBody("x".repeat(ManagedConfigPolicy.MAX_BYTES + 1)));
        assertFailure(read(false));
        assertEquals(0, cache.writes);
    }

    @Test public void rejectsOversizedChunkedBody() {
        server.enqueue(new MockResponse().setChunkedBody("x".repeat(ManagedConfigPolicy.MAX_BYTES + 1), 4096));
        assertFailure(read(false));
        assertEquals(0, cache.writes);
    }

    @Test public void acceptsBodyAtByteLimit() {
        String body = "x".repeat(ManagedConfigPolicy.MAX_BYTES);
        server.enqueue(new MockResponse().setBody(body));
        assertEquals(body, read(false).contents);
    }

    @Test(timeout = 5000) public void slowServerFailsAtInjectedCallTimeout() {
        fetcher = new ManagedConfigFetcher(client.newBuilder().callTimeout(200, TimeUnit.MILLISECONDS).build(), () -> now);
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
        assertFailure(read(false));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void refetchesOnResumeOnlyAfterHour() {
        server.enqueue(new MockResponse().setBody(BODY));
        server.enqueue(new MockResponse().setBody("next"));
        assertEquals(BODY, read(false).contents);
        now = HOUR - 1;
        assertEquals(BODY, read(true).contents);
        assertEquals(1, server.getRequestCount());
        now = HOUR;
        assertEquals("next", read(true).contents);
        assertEquals(2, server.getRequestCount());
    }

    @Test public void failuresAreAlsoThrottled() {
        server.enqueue(new MockResponse().setResponseCode(503));
        assertFailure(read(false));
        now = 59_999;
        assertFailure(read(true));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void retriesAFailedBootFetchAfterOneMinuteWithoutResume() {
        server.enqueue(new MockResponse().setResponseCode(503));
        server.enqueue(new MockResponse().setBody(BODY));
        assertFailure(read(false));
        now = 60_000;
        assertEquals(BODY, read(false).contents);
        assertEquals(2, server.getRequestCount());
    }

    @Test public void failedRefreshKeepsAcceptedCache() {
        server.enqueue(new MockResponse().setBody(BODY));
        assertEquals(BODY, read(false).contents);
        assertTrue(fetcher.accept(cache, BODY));
        now = HOUR;
        server.enqueue(new MockResponse().setResponseCode(503));
        ManagedConfigFetcher.Result result = read(true);
        assertEquals(BODY, result.contents);
        assertEquals("fetch failed", result.error);
        assertEquals(BODY, cache.body);
        assertEquals(1, cache.writes);
    }

    @Test public void writesCacheOnlyWhenDownloadedBodyAccepted() {
        server.enqueue(new MockResponse().setBody(BODY));
        read(false);
        assertEquals(0, cache.writes);
        assertTrue(fetcher.accept(cache, "different body"));
        assertEquals(0, cache.writes);
        assertTrue(fetcher.accept(cache, BODY));
        assertEquals(url(), cache.url);
        assertEquals(BODY, cache.body);
        assertEquals(1, cache.writes);
    }

    @Test public void unacceptedDownloadDoesNotReplaceLastGoodCache() {
        cache.write(url(), BODY);
        server.enqueue(new MockResponse().setBody("invalid json"));
        assertEquals("invalid json", read(false).contents);
        now = HOUR;
        server.enqueue(new MockResponse().setResponseCode(503));
        assertEquals(BODY, read(true).contents);
        assertEquals(1, cache.writes);
    }

    @Test public void cacheIsScopedToUrl() {
        cache.write(server.url("/other.json").toString(), BODY);
        server.enqueue(new MockResponse().setResponseCode(503));
        assertFailure(read(false));
    }

    @Test public void reportsCacheCommitFailure() {
        server.enqueue(new MockResponse().setBody(BODY));
        read(false);
        cache.writeSucceeds = false;
        assertFalse(fetcher.accept(cache, BODY));
    }

    private String url() { return server.url("/config.json").toString(); }
    private ManagedConfigFetcher.Result read(boolean resumed) { return fetcher.read(url(), resumed, cache); }
    private void assertFailure(ManagedConfigFetcher.Result result) {
        assertNull(result.contents);
        assertEquals("fetch failed", result.error);
    }

    private static final class MemoryCache implements ManagedConfigFetcher.Cache {
        String url;
        String body;
        int writes;
        boolean writeSucceeds = true;
        @Override public String read(String requestedUrl) { return requestedUrl.equals(url) ? body : null; }
        @Override public boolean write(String url, String body) {
            if (!writeSucceeds) return false;
            this.url = url;
            this.body = body;
            writes++;
            return true;
        }
    }
}
