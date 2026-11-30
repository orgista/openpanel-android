package com.orgista.openpanel

import android.annotation.SuppressLint
import android.content.Context
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject

/** One poll of the player page: queued iframe API events plus the current playhead. */
data class YouTubePlayerPoll(
    val ready: Boolean,
    val state: Int?,
    val sample: YouTubeWatchTracker.Sample?,
    val events: List<Event>,
) {
    data class Event(val type: String, val data: Int, val sample: YouTubeWatchTracker.Sample?)

    companion object {
        /** evaluateJavascript returns the page's string as a JSON literal. */
        fun parse(result: String?): YouTubePlayerPoll? {
            if (result.isNullOrEmpty() || result == "null") return null
            return try {
                val json = JSONObject(JSONArray("[$result]").getString(0))
                val events = json.optJSONArray("events") ?: JSONArray()
                YouTubePlayerPoll(json.optBoolean("ready"), if (json.has("state")) json.optInt("state") else null, sample(json),
                    (0 until events.length()).mapNotNull { events.optJSONObject(it) }.map { Event(it.optString("type"), it.optInt("data"), sample(it)) })
            } catch (_: org.json.JSONException) { null }
        }

        private fun sample(json: JSONObject): YouTubeWatchTracker.Sample? = if (!json.has("time")) null else YouTubeWatchTracker.Sample(
            json.optString("videoId").takeIf(YouTubePlayback::validVideo).orEmpty(), json.optString("title").take(300),
            json.optString("channelId").takeIf(YouTubePlayback::validChannel).orEmpty(),
            json.optDouble("time").takeIf { it.isFinite() } ?: 0.0, json.optDouble("duration").takeIf { it.isFinite() } ?: 0.0)
    }
}

/**
 * The isolated player: a WebView with no JavaScript interface, holding only the youtube-nocookie iframe
 * (sandboxed without top navigation or popups). Native code reads the iframe API through evaluateJavascript;
 * nothing in the page can call into the app.
 */
object YouTubePlayerWebView {
    fun page(embedUrl: String, touch: Boolean, resume: Double?): String {
        val config = JSONObject().put("resume", resume ?: JSONObject.NULL).toString()
        // Remote: the frame fills the screen. Touch: a centred 16:9 frame (the web's .yt-frame), so YouTube lifts
        // captions above its controls; it is sized in pixels by the script, never with viewport units.
        val frame = "left:0;top:0;width:100%;height:100%"
        return """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{position:absolute;border:0;background:#000;$frame}</style></head>
<body><iframe id="openpanel-youtube-player" src="${html(embedUrl)}" allow="autoplay; encrypted-media; picture-in-picture; fullscreen" allowfullscreen
sandbox="allow-scripts allow-same-origin allow-presentation" tabindex="-1"></iframe>
<script>(function(){var config=$config,queue=[],player=null,ready=false;
function fit(){if(!$touch)return;var f=document.getElementById("openpanel-youtube-player"),w=innerWidth,h=innerHeight,fw=Math.min(w,h*16/9),fh=Math.min(h,w*9/16);
f.style.width=fw+"px";f.style.height=fh+"px";f.style.left=(w-fw)/2+"px";f.style.top=(h-fh)/2+"px"}
addEventListener("resize",fit);fit();
function data(t){var d={};try{d=t.getVideoData()||{}}catch(e){}var time=0,duration=0;try{time=+t.getCurrentTime()||0;duration=+t.getDuration()||0}catch(e){}
return{videoId:d.video_id||"",title:d.title||"",channelId:d.channel_id||"",time:time,duration:duration}}
window.openpanelPlayer={poll:function(){var out={ready:ready,events:queue};queue=[];if(player&&ready){var d=data(player);for(var k in d)out[k]=d[k];try{out.state=player.getPlayerState()}catch(e){}}return JSON.stringify(out)},
load:function(id){if(player&&ready&&player.loadVideoById){player.loadVideoById(id);return true}return false}};
window.onYouTubeIframeAPIReady=function(){player=new YT.Player("openpanel-youtube-player",{events:{
onReady:function(e){ready=true;if(config.resume)try{e.target.seekTo(config.resume,true)}catch(x){}queue.push({type:"ready"})},
onStateChange:function(e){var d=data(e.target);d.type="state";d.data=e.data;queue.push(d)},
onError:function(e){queue.push({type:"error",data:+e.data||0})}}})};
var s=document.createElement("script");s.src="https://www.youtube.com/iframe_api";s.async=true;s.onerror=function(){queue.push({type:"api-error"})};document.head.appendChild(s)})();</script>
</body></html>"""
    }

    private fun html(value: String) = value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, onFullscreen: (View?, WebChromeClient.CustomViewCallback?) -> Unit): WebView = WebView(context).apply {
        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(android.graphics.Color.BLACK)
        isFocusable = false
        isFocusableInTouchMode = false
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportZoom(false)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !YouTubePlayback.navigationAllowed(request.url.toString(), request.isForMainFrame)

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // The player origin exists only as this page's base URL; nothing else from it may load.
                return if (request.url.host == java.net.URI(YouTubePlayback.PLAYER_ORIGIN).host)
                    WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0))) else null
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean = false
            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
            override fun onShowCustomView(view: View, callback: CustomViewCallback) { onFullscreen(view, callback) }
            override fun onHideCustomView() { onFullscreen(null, null) }
        }
    }

    fun load(view: WebView, playable: YouTubePlayable, touch: Boolean, resume: Double?) {
        view.loadDataWithBaseURL("${YouTubePlayback.PLAYER_ORIGIN}/", page(YouTubePlayback.embedUrl(playable), touch, resume), "text/html", "utf-8", null)
    }

    fun poll(view: WebView, result: (YouTubePlayerPoll?) -> Unit) {
        view.evaluateJavascript("window.openpanelPlayer?window.openpanelPlayer.poll():null") { result(YouTubePlayerPoll.parse(it)) }
    }

    fun loadVideo(view: WebView, videoId: String, result: (Boolean) -> Unit) {
        require(YouTubePlayback.validVideo(videoId))
        view.evaluateJavascript("window.openpanelPlayer?window.openpanelPlayer.load(${JSONObject.quote(videoId)}):false") { result(it == "true") }
    }
}
