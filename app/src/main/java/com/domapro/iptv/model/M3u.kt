package com.domapro.iptv.model

enum class MediaType {
    LIVE, MOVIE, SERIES
}

data class Channel(
    val name: String,
    val url: String,
    val logoUrl: String? = null,
    val group: String = "Other",
    val mediaType: MediaType = MediaType.LIVE,
    val seriesId: String? = null
) {
    val id: String
        get() = seriesId?.let { "series:$it" } ?: "$name|$url"
}

object M3uParser {
    fun parse(text: String): List<Channel> {
        val lines = text.lines()
        val channels = mutableListOf<Channel>()
        var metadata: String? = null

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            if (trimmed.startsWith("#EXTINF", ignoreCase = true)) {
                metadata = trimmed
            } else if (!trimmed.startsWith("#") && metadata != null) {
                val name = metadata
                    .substringAfterLast(",", "")
                    .trim()
                    .ifBlank { trimmed.substringAfterLast('/') }
                val logo = attribute(metadata, "tvg-logo")
                val group = attribute(metadata, "group-title")?.ifBlank { "Other" } ?: "Other"
                channels.add(Channel(name, trimmed, logo, group))
                metadata = null
            }
        }
        return channels.distinctBy { it.id }
    }

    private fun attribute(metadata: String, name: String): String? {
        val regex = Regex("(?i)(?:^|\\s)" + name + "\\s*=\\s*\"([^\"]*)\"")
        return regex.find(metadata)?.groupValues?.get(1)
            ?: Regex("""(?i)(?:^|\s)$name\s*=\s*([^,\s]+)""").find(metadata)?.groupValues?.get(1)
    }
}
