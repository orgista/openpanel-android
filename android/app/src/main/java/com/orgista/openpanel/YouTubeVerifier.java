package com.orgista.openpanel;

import android.os.Build;
import android.text.Html;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import static com.orgista.openpanel.OptionalApps.put;

/**
 * YouTube channel verification and shelf catalog fetching, moved out of SystemBridgePlugin so
 * the plugin and the native Admin/onboarding/Home code share it without a WebView.
 */
final class YouTubeVerifier {
    static final OkHttpClient HTTP_CLIENT = new OkHttpClient.Builder()
        .dns(Ipv4FirstDns.INSTANCE)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build();

    private YouTubeVerifier() {}

    static final class YouTubeVerificationException extends Exception {
        final String code;
        YouTubeVerificationException(String message, String code) { super(message); this.code = code; }
    }

    static String webUserAgent() {
        return "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE
            + ") AppleWebKit/537.36 Chrome/126 Mobile Safari/537.36";
    }

    static Request.Builder request(String url, String accept) {
        return new Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("Accept-Encoding", "identity")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("User-Agent", webUserAgent());
    }

    static Request.Builder getRequest(String url, String accept) {
        return request(url, accept).get();
    }

    static String readResponseBody(Response response) throws Exception {
        if (response.body() == null) return "";
        return readStream(response.body().byteStream());
    }

    static String readStream(InputStream stream) throws Exception {
        if (stream == null) return "";
        StringBuilder body = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                // Re-add the stripped line separator so values that span line
                // breaks aren't silently concatenated (the channel-resolver and
                // feed regexes depend on the original newlines being present).
                body.append(line).append('\n');
                if (body.length() > 2_000_000) {
                    throw new IllegalArgumentException("YouTube returned an unexpectedly large channel page");
                }
            }
        }
        return body.toString();
    }

    static String plainText(String value) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString();
        }
        //noinspection deprecation
        return Html.fromHtml(value).toString();
    }

    static YouTubeChannelResolver.ResolvedChannel verifyAtUrl(String lookupUrl) throws Exception {
        Request request = getRequest(lookupUrl, "text/html,application/xhtml+xml").build();
        try (Response httpResponse = HTTP_CLIENT.newCall(request).execute()) {
            int status = httpResponse.code();
            String body = readResponseBody(httpResponse);
            if (status == 404) throw new YouTubeVerificationException("That exact YouTube channel was not found. Try its unique @handle.", "YOUTUBE_CHANNEL_NOT_FOUND");
            if (status == 429) throw new YouTubeVerificationException("YouTube is temporarily limiting channel verification. Try again shortly.", "YOUTUBE_CHANNEL_RATE_LIMITED");
            if (status < 200 || status >= 300) throw new YouTubeVerificationException("YouTube channel verification could not connect", "YOUTUBE_CHANNEL_LOOKUP_FAILED");
            return YouTubeChannelResolver.parseVerifiedPage(body);
        }
    }

    static JSONObject channelResult(String channelId, String canonicalUrl, String rawTitle, String thumbnailUrl) {
        JSONObject channel = new JSONObject();
        put(channel, "kind", "channel");
        put(channel, "sourceId", channelId);
        put(channel, "sourceUrl", canonicalUrl);
        String title = plainText(rawTitle);
        put(channel, "title", title);
        put(channel, "channelTitle", title);
        put(channel, "thumbnailUrl", thumbnailUrl == null ? JSONObject.NULL : thumbnailUrl);
        return channel;
    }

    /** Network call: run off the main thread. Callers recheck their admin gate after it returns. */
    static JSONObject verifyChannel(String input) throws Exception {
        YouTubeChannelResolver.ResolvedChannel resolved = verifyAtUrl(YouTubeChannelResolver.lookupUrl(input));
        return channelResult(resolved.channelId, resolved.canonicalUrl, resolved.title, resolved.thumbnailUrl);
    }

    static YouTubeShelfSource resolveShelfChannel(String input) throws Exception {
        YouTubeChannelResolver.ResolvedChannel channel = verifyAtUrl(YouTubeChannelResolver.lookupUrl(input));
        return new YouTubeShelfSource("channel:" + channel.channelId, "channel", "UU" + channel.channelId.substring(2),
            channel.channelId, plainText(channel.title), channel.thumbnailUrl, 0L, "playlist");
    }

    static List<YouTubeShelfVideo> shelfVideos(String channelId) throws Exception {
        List<YouTubeShelfVideo> videos = new ArrayList<>();
        try (Response response = HTTP_CLIENT.newCall(getRequest(
            YouTubeChannelCatalogParser.pageUrl(channelId), "text/html,application/xhtml+xml").build()).execute()) {
            if (!response.isSuccessful()) throw new java.io.IOException("YouTube catalog unavailable");
            YouTubeChannelCatalogParser.InitialPage page = YouTubeChannelCatalogParser.parseInitialPage(readResponseBody(response), channelId);
            for (YouTubeChannelCatalogParser.CatalogVideo video : page.videos) {
                videos.add(new YouTubeShelfVideo(video.videoId, plainText(video.title), channelId, "", video.publishedAt, video.duration, false));
            }
            return videos;
        } catch (Exception catalogUnavailable) {
            try (Response response = HTTP_CLIENT.newCall(getRequest(
                YouTubeChannelFeedParser.feedUrl(channelId), "application/atom+xml").build()).execute()) {
                if (!response.isSuccessful()) throw new java.io.IOException("YouTube feed unavailable", catalogUnavailable);
                YouTubeChannelFeedParser.ParsedFeed feed = YouTubeChannelFeedParser.parse(readResponseBody(response), channelId);
                for (YouTubeChannelFeedParser.FeedVideo video : feed.videos) {
                    videos.add(new YouTubeShelfVideo(video.videoId, plainText(video.title), channelId, plainText(feed.channelTitle), video.publishedAt, null, false));
                }
                return videos;
            }
        }
    }
}
