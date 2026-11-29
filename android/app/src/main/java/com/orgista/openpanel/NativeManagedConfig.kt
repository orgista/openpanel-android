package com.orgista.openpanel

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.LocalDate

/** The managed wire schema, kept aligned with managedSettings.ts until its deletion. */
object NativeManagedConfig {
    fun parse(raw: String): JSONObject? = try {
        require(raw.toByteArray(Charsets.UTF_8).size <= ManagedConfigPolicy.MAX_BYTES)
        val root = JSONObject(raw)
        require(root.opt("version") is Number && root.optInt("version") in 1..2 && root.getDouble("version") == root.getInt("version").toDouble())
        objectField(root, "tablet") { tablet ->
            field(tablet, "name") { it is String && it.trim().length <= 24 }
            field(tablet, "icon") { it in NativeAdminContentPolicy.tabletIcons }
            field(tablet, "color") { it in listOf("#597a96", "#60877d", "#8a7396", "#ac7884", "#a17c59", "#8c8855", "#62718e", "#76777d") }
        }
        field(root, "links") { value -> items(value, 100).all { link ->
            link is JSONObject && text(link.opt("title")) && https(link.opt("url"))
        } }
        field(root, "youtubeChannels") { value -> items(value, 100).all { it is String && channel(it) } }
        field(root, "seasons") { value ->
            val dates = mutableSetOf<String>()
            items(value, 366).all { entry ->
                require(entry is JSONObject && text(entry.opt("name")))
                val from = entry.getString("from")
                require(from.matches(Regex("\\d{2}-\\d{2}")))
                LocalDate.parse("2000-$from")
                require(dates.add(from))
                val wallpapers = items(entry.opt("wallpapers"), 5)
                wallpapers.isNotEmpty() && wallpapers.all { it is String &&
                    if (it.startsWith("file:")) ManagedWallpaperFiles.validName(it.removePrefix("file:")) else it.matches(Regex("[\\w-]+")) }
            }
        }
        objectField(root, "timeLimits") { limits ->
            listOf("weekdayMinutes", "weekendMinutes", "earnedCapMinutes").forEach { key -> field(limits, key) { integer(it, 0, 1440) } }
            field(limits, "quizBreakMinutes") { integer(it, 0, 60) && (it as Number).toInt() in listOf(0, 20, 30, 45, 60) }
            objectField(limits, "downtime", ::downtime)
        }
        field(root, "quizzes") { value -> items(value, 20).all { entry ->
            require(entry is JSONObject && entry.keys().asSequence().all { it in setOf("name", "reward", "questions") })
            require(text(entry.opt("name"), 80) && integer(entry.opt("reward"), 1, 60))
            val questions = items(entry.opt("questions"), 50)
            questions.isNotEmpty() && questions.all { question ->
                require(question is JSONObject && question.keys().asSequence().all { it in setOf("q", "answers", "correct") })
                val answers = items(question.opt("answers"), 4)
                text(question.opt("q"), 500) && answers.size >= 2 && answers.all { text(it, 200) } && integer(question.opt("correct"), 0, answers.lastIndex)
            }
        } }
        if (root.getInt("version") == 2) validateV2(root)
        else listOf("profile", "revision", "apps", "downtime", "volumeCap", "lockScreen", "weather", "catalogs", "notificationSound", "admin", "kiosk").forEach(root::remove)
        root
    } catch (_: org.json.JSONException) { null }
      catch (_: IllegalArgumentException) { null }
      catch (_: java.time.DateTimeException) { null }

    private fun validateV2(root: JSONObject) {
        field(root, "profile") { text(it, 64) }
        field(root, "revision") { it is Number && it.toDouble().isFinite() && it.toDouble() in 0.0..9_007_199_254_740_991.0 && it.toDouble() == kotlin.math.floor(it.toDouble()) }
        objectField(root, "apps") { apps ->
            listOf("allowed", "hidden").forEach { key -> field(apps, key) { value ->
                items(value, 500).all { it is String && it.matches(Regex("[A-Za-z][\\w]*(\\.[A-Za-z][\\w]*)+")) }
            } }
        }
        objectField(root, "downtime", ::downtime)
        field(root, "volumeCap") { it == "off" || integer(it, 1, 100) }
        objectField(root, "lockScreen") { lock ->
            field(lock, "enabled") { it is Boolean }
            field(lock, "clockStyle") { it in listOf("digital", "date", "analog") }
            field(lock, "background") { it in listOf("wallpaper", "black") }
        }
        objectField(root, "weather") { weather ->
            field(weather, "enabled") { it is Boolean }
            field(weather, "unit") { it in listOf("celsius", "fahrenheit") }
            objectField(weather, "place") { place ->
                require(text(place.opt("name")))
                require(number(place.opt("latitude"), 90.0) && number(place.opt("longitude"), 180.0))
            }
            require(weather.opt("enabled") != true || weather.has("place"))
        }
        field(root, "catalogs") { value -> items(value, 50).all { entry ->
            entry is JSONObject && https(entry.opt("url")) && (!entry.has("name") || entry.opt("name") is String)
        } }
        field(root, "notificationSound") { it in listOf("chime", "ripple", "bell", "tap", "drop", "pop") }
        objectField(root, "admin") { require(it.opt("pinHash") is String && it.getString("pinHash").matches(Regex("pbkdf2-sha256:(?:[\\da-f]{2}){8,64}:[\\da-f]{64}"))) }
        objectField(root, "kiosk") { kiosk ->
            field(kiosk, "screenSaverMinutes") { integer(it, 1, 60) }
            field(kiosk, "youtubeRecommendAfter") { integer(it, 0, 10) && (it as Number).toInt() in listOf(0, 3, 5, 10) }
            listOf("youtubeSameChannelRecommendations", "youtubeAutoplay", "library").forEach { key -> field(kiosk, key) { it is Boolean } }
        }
    }

    private fun field(root: JSONObject, key: String, valid: (Any?) -> Boolean) { require(!root.has(key) || valid(root.opt(key))) }
    private fun objectField(root: JSONObject, key: String, validate: (JSONObject) -> Unit) {
        if (root.has(key)) validate(root.getJSONObject(key))
    }
    private fun items(value: Any?, max: Int): List<Any> {
        require(value is JSONArray && value.length() <= max)
        return (0 until value.length()).map(value::get)
    }
    private fun text(value: Any?, max: Int = Int.MAX_VALUE) = value is String && value.trim().isNotEmpty() && value.length <= max
    private fun integer(value: Any?, min: Int, max: Int) = value is Number && value.toDouble().isFinite() && value.toDouble() in min.toDouble()..max.toDouble() && value.toDouble() == value.toInt().toDouble()
    private fun number(value: Any?, max: Double) = value is Number && value.toDouble().isFinite() && kotlin.math.abs(value.toDouble()) <= max
    private fun downtime(value: JSONObject) {
        val clock = Regex("([01]\\d|2[0-3]):[0-5]\\d")
        require(value.opt("from") is String && value.getString("from").matches(clock) && value.opt("until") is String && value.getString("until").matches(clock))
    }
    private fun https(value: Any?): Boolean = value is String && try {
        val uri = URI(value)
        uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null
    } catch (_: java.net.URISyntaxException) { false }
    private fun channel(value: String): Boolean {
        if (value.matches(Regex("UC[\\w-]{22}"))) return true
        return try {
            val uri = URI(if (value.startsWith("https://") || value.startsWith("http://")) value else "https://$value")
            val host = uri.host.orEmpty().lowercase(java.util.Locale.ROOT)
            (host == "youtube.com" || host.endsWith(".youtube.com")) && YouTubeChannelResolver.lookupUrl(value).isNotEmpty()
        } catch (_: java.net.URISyntaxException) { false }
          catch (_: IllegalArgumentException) { false }
    }
}

class NativeManagedConfigRepository(private val context: android.content.Context) {
    private val sources = ManagedConfigSources()
    fun refresh(resumed: Boolean = false) {
        if (resumed) sources.resume()
        val candidates = sources.read(context).getJSONArray("candidates")
        for (index in 0 until candidates.length()) {
            val candidate = candidates.getJSONObject(index)
            val contents = candidate.opt("contents") as? String ?: continue
            val parsed = NativeManagedConfig.parse(contents) ?: continue
            sources.accept(context, candidate.optString("source"), contents)
            ManagedSettingsFile.accept(parsed.toString())
            return
        }
        sources.accept(context, null, null)
    }
}
