package app.iduanju.core.plugin

import app.iduanju.core.util.Base64Codec
import org.json.JSONObject

/** Secure plugin image references shared by video covers and illustrated text content. */
object PluginMedia {
    const val scheme = "idjimg://"

    data class Ref(val plugin: String, val url: String, val headers: Map<String, String>, val transform: JSONObject?)

    fun ref(plugin: String, url: String, headers: Map<String, String> = emptyMap(), transform: JSONObject? = null): String {
        if (url.isEmpty()) return ""
        val payload = JSONObject().put("u", url)
        headers.filterKeys { it.lowercase() in PluginOut.allowedHeaders }.takeIf { it.isNotEmpty() }
            ?.let { payload.put("h", JSONObject(it)) }
        if (transform != null && transform.length() > 0) payload.put("t", transform)
        return scheme + plugin + "/" + Base64Codec.encodeUrlNoPadding(payload.toString().toByteArray())
    }

    fun parse(ref: String): Ref? {
        if (!ref.startsWith(scheme)) return null
        val rest = ref.removePrefix(scheme)
        val separator = rest.lastIndexOf('/')
        if (separator <= 0) return null
        val payload = runCatching {
            JSONObject(String(Base64Codec.decodeUrl(rest.substring(separator + 1))))
        }.getOrNull() ?: return null
        val url = payload.optString("u").ifEmpty { return null }
        val headers = payload.optJSONObject("h")?.let { source ->
            source.keys().asSequence().associateWith { source.optString(it) }
        }.orEmpty()
        return Ref(rest.substring(0, separator), url, headers, payload.optJSONObject("t"))
    }

    fun aes(transform: JSONObject, data: ByteArray): ByteArray {
        val encoding = transform.optString("keyEncoding", "utf8")
        val key = PluginHost.dec(transform.optString("key"), encoding)
        val iv = transform.optString("iv").takeIf { it.isNotEmpty() }?.let { PluginHost.dec(it, encoding) }
        val input = if (transform.optString("encoding") == "base64") PluginHost.dec(String(data), "base64") else data
        return PluginHost.aes(
            false,
            transform.optString("mode", "cbc"),
            key,
            iv,
            input,
            transform.optString("padding", "pkcs7") != "none",
        )
    }

    fun xor(transform: JSONObject, data: ByteArray): ByteArray {
        val key = PluginHost.dec(transform.optString("key"), transform.optString("keyEncoding", "utf8"))
        if (key.isEmpty()) return data
        val limit = if (transform.has("maxBytes")) transform.optInt("maxBytes", data.size) else data.size
        val length = minOf(maxOf(0, limit), data.size)
        val decoded = data.copyOf().also { bytes ->
            for (index in 0 until length) {
                bytes[index] = (bytes[index].toInt() xor key[index % key.size].toInt()).toByte()
            }
        }
        return unwrapDataUrl(transform, decoded)
    }

    /** Stripe reordering is a generic declared image transform used by plugin media references. */
    fun stripes(height: Int, count: Int): List<Triple<Int, Int, Int>> {
        if (count <= 1 || height < count) return emptyList()
        val remainder = height % count
        return (0 until count).map { index ->
            var bandHeight = height / count
            val sourceY = height - bandHeight * (index + 1) - remainder
            var destinationY = bandHeight * index
            if (index == 0) bandHeight += remainder else destinationY += remainder
            Triple(sourceY, destinationY, bandHeight)
        }
    }

    private fun unwrapDataUrl(transform: JSONObject, data: ByteArray): ByteArray {
        val header = String(data, 0, minOf(64, data.size), Charsets.UTF_8)
        if (!transform.optBoolean("dataUrl", false) && !header.startsWith("data:image/", ignoreCase = true)) return data
        val marker = header.indexOf(";base64,", ignoreCase = true)
        if (marker < 0) return data
        val offset = header.substring(0, marker + 8).toByteArray(Charsets.UTF_8).size
        val base64 = String(data, offset, data.size - offset, Charsets.UTF_8).replace(Regex("\\s+"), "")
        return PluginHost.dec(base64, "base64")
    }
}
