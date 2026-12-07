package fr.poignet.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Publication GitHub (« Release ») contenant un APK. Le numéro de version figure dans le texte : `versionCode: 7`. */
data class AppRelease(val versionName: String, val versionCode: Int, val notes: String, val url: String, val size: Long) {
    companion object {
        fun parse(json: String): AppRelease? = runCatching {
            val j = Json.parseToJsonElement(json).jsonObject
            val apk = j["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it.str("name")?.endsWith(".apk") == true } ?: return null
            val body = j.str("body").orEmpty()
            val code = Regex("versionCode:\\s*(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            AppRelease(
                versionName = j.str("tag_name").orEmpty().removePrefix("v"),
                versionCode = code,
                notes = body.lines().filterNot { "versionCode:" in it }.joinToString("\n").trim(),
                url = apk.str("browser_download_url") ?: return null,
                size = apk["size"]?.jsonPrimitive?.longOrNull ?: 0,
            )
        }.getOrNull()

        private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    }
}
