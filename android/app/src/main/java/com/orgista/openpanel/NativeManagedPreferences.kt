package com.orgista.openpanel

import org.json.JSONObject

/** Converts the accepted file's wire schema to the same preference keys used by PanelStore. */
object NativeManagedPreferences {
    private fun text(value: Any?) = (value as? String)?.trim()?.take(80).orEmpty()

    fun tablet(raw: JSONObject?): JSONObject {
        val result = JSONObject()
        if (raw == null || raw.optInt("version") !in setOf(1, 2)) return result
        raw.optJSONObject("tablet")?.let { tablet ->
            if (tablet.has("name")) result.put("tabletName", tablet.getString("name").trim())
            if (tablet.has("icon")) result.put("tabletIcon", tablet.getString("icon"))
            if (tablet.has("color")) result.put("tabletColor", tablet.getString("color"))
        }
        if (raw.optInt("version") != 2) return result
        raw.optJSONObject("lockScreen")?.let { lock ->
            if (lock.has("enabled")) result.put("lockScreenEnabled", lock.getBoolean("enabled"))
            if (lock.has("clockStyle")) result.put("clockStyle", lock.getString("clockStyle"))
            if (lock.has("background")) result.put("lockBackground", lock.getString("background"))
        }
        raw.optJSONObject("weather")?.let { weather ->
            if (weather.has("enabled")) result.put("weatherEnabled", weather.getBoolean("enabled"))
            if (weather.has("unit")) result.put("weatherUnit", weather.getString("unit"))
            weather.optJSONObject("place")?.let { place ->
                result.put("weatherPlace", JSONObject().put("name", place.getString("name").trim().take(80))
                    .put("region", text(place.opt("region"))).put("country", text(place.opt("country")))
                    .put("latitude", place.getDouble("latitude")).put("longitude", place.getDouble("longitude")))
            }
        }
        return result
    }
}
