package com.domapro.iptv.model

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject

data class XtreamCredentials(
    val baseUrl: String,
    val username: String,
    val password: String
)

data class XtreamCatalog(
    val live: List<Channel>,
    val movies: List<Channel>,
    val series: List<Channel>
)

data class XtreamEpisode(
    val season: String,
    val episodeNumber: String,
    val title: String,
    val url: String,
    val imageUrl: String?
)

object XtreamLoader {
    fun loadCatalog(client: OkHttpClient, credentials: XtreamCredentials): XtreamCatalog {
        val baseUrl = credentials.baseUrl.trim().trimEnd('/').toHttpUrl()

        val liveCategories = getCategories(
            client,
            apiUrl(baseUrl, credentials, "get_live_categories")
        )
        val liveStreams = getArray(
            client,
            apiUrl(baseUrl, credentials, "get_live_streams")
        )
        val live = buildChannels(
            liveStreams,
            liveCategories,
            credentials,
            baseUrl,
            "live",
            MediaType.LIVE
        )

        val movieCategories = getCategories(
            client,
            apiUrl(baseUrl, credentials, "get_vod_categories")
        )
        val movieStreams = getArray(
            client,
            apiUrl(baseUrl, credentials, "get_vod_streams")
        )
        val movies = buildChannels(
            movieStreams,
            movieCategories,
            credentials,
            baseUrl,
            "movie",
            MediaType.MOVIE
        )

        val seriesCategories = getCategories(
            client,
            apiUrl(baseUrl, credentials, "get_series_categories")
        )
        val seriesStreams = getArray(
            client,
            apiUrl(baseUrl, credentials, "get_series")
        )
        val series = buildSeriesChannels(seriesStreams, seriesCategories)

        return XtreamCatalog(live, movies, series)
    }

    fun loadSeriesEpisodes(
        client: OkHttpClient,
        credentials: XtreamCredentials,
        seriesId: String
    ): List<XtreamEpisode> {
        val baseUrl = credentials.baseUrl.trim().trimEnd('/').toHttpUrl()
        val info = getJson(
            client,
            apiUrl(baseUrl, credentials, "get_series_info", "series_id" to seriesId)
        ) as? JSONObject ?: return emptyList()
        if (info.has("error")) {
            throw IllegalStateException(info.optString("error"))
        }
        val episodesBySeason = info.optJSONObject("episodes") ?: return emptyList()
        val episodes = mutableListOf<XtreamEpisode>()
        val seasonKeys = episodesBySeason.keys()
        while (seasonKeys.hasNext()) {
            val season = seasonKeys.next()
            val seasonEpisodes = episodesBySeason.optJSONArray(season) ?: continue
            for (i in 0 until seasonEpisodes.length()) {
                val item = seasonEpisodes.optJSONObject(i) ?: continue
                val episodeId = item.optString("id")
                if (episodeId.isBlank()) continue
                val extension = item.optString("container_extension")
                    .trim()
                    .trimStart('.')
                    .ifBlank { "mp4" }
                val title = item.optString("title").ifBlank {
                    item.optString("episode_num").ifBlank { "Episode ${i + 1}" }
                }
                val image = item.optJSONObject("info")
                    ?.optString("movie_image")
                    ?.takeIf { it.isNotBlank() }
                episodes.add(
                    XtreamEpisode(
                        season = season,
                        episodeNumber = item.optString("episode_num").ifBlank { "${i + 1}" },
                        title = title,
                        url = streamUrl(baseUrl, "series", credentials, episodeId, extension),
                        imageUrl = image
                    )
                )
            }
        }
        return episodes.sortedWith(
            compareBy<XtreamEpisode> { it.season.toIntOrNull() ?: Int.MAX_VALUE }
                .thenBy { it.episodeNumber.toIntOrNull() ?: Int.MAX_VALUE }
        )
    }

    private fun apiUrl(
        baseUrl: okhttp3.HttpUrl,
        credentials: XtreamCredentials,
        action: String,
        vararg parameters: Pair<String, String>
    ): String {
        val builder = baseUrl.newBuilder()
            .addPathSegment("player_api.php")
            .addQueryParameter("username", credentials.username)
            .addQueryParameter("password", credentials.password)
            .addQueryParameter("action", action)
        parameters.forEach { (name, value) -> builder.addQueryParameter(name, value) }
        return builder.build().toString()
    }

    private fun streamUrl(
        baseUrl: okhttp3.HttpUrl,
        path: String,
        credentials: XtreamCredentials,
        streamId: String,
        extension: String
    ): String = baseUrl.newBuilder()
        .addPathSegment(path)
        .addPathSegment(credentials.username)
        .addPathSegment(credentials.password)
        .addPathSegment("$streamId.$extension")
        .build()
        .toString()

    private fun getCategories(
        client: OkHttpClient,
        url: String
    ): Map<String, String> {
        val result = when (val response = getJson(client, url)) {
            is JSONArray -> response
            is JSONObject -> {
                if (response.has("error")) {
                    throw IllegalStateException(response.optString("error"))
                }
                throw IllegalStateException("Unexpected categories response")
            }
            else -> throw IllegalStateException("Empty categories response")
        }
        val categories = mutableMapOf<String, String>()
        for (i in 0 until result.length()) {
            val item = result.getJSONObject(i)
            categories[item.optString("category_id")] =
                item.optString("category_name", "Other")
        }
        return categories
    }

    private fun getArray(client: OkHttpClient, url: String): JSONArray {
        return when (val result = getJson(client, url)) {
            is JSONArray -> result
            is JSONObject -> {
                if (result.has("error")) {
                    throw IllegalStateException(result.optString("error"))
                }
                throw IllegalStateException("Unexpected playlist response")
            }
            else -> throw IllegalStateException("Empty playlist response")
        }
    }

    private fun buildChannels(
        streams: JSONArray,
        categories: Map<String, String>,
        credentials: XtreamCredentials,
        baseUrl: okhttp3.HttpUrl,
        path: String,
        mediaType: MediaType
    ): List<Channel> {
        val channels = mutableListOf<Channel>()
        for (i in 0 until streams.length()) {
            val item = streams.getJSONObject(i)
            val streamId = item.optString("stream_id").ifBlank {
                item.optString("movie_id")
            }
            if (streamId.isBlank()) continue
            val extension = item.optString("container_extension")
                .trim()
                .trimStart('.')
                .ifBlank { if (mediaType == MediaType.LIVE) "m3u8" else "mp4" }
            val name = item.optString("name").ifBlank {
                item.optString("stream_display_name").ifBlank { "Channel $streamId" }
            }
            val categoryId = item.optString("category_id")
            val group = categories[categoryId]?.ifBlank { "Other" } ?: "Other"
            val logo = item.optString("stream_icon").takeIf { it.isNotBlank() }
                ?: item.optString("cover").takeIf { it.isNotBlank() }
            channels.add(
                Channel(
                    name = name,
                    url = streamUrl(baseUrl, path, credentials, streamId, extension),
                    logoUrl = logo,
                    group = group,
                    mediaType = mediaType
                )
            )
        }
        return channels.distinctBy { it.id }
    }

    private fun buildSeriesChannels(
        streams: JSONArray,
        categories: Map<String, String>
    ): List<Channel> {
        val channels = mutableListOf<Channel>()
        for (i in 0 until streams.length()) {
            val item = streams.getJSONObject(i)
            val seriesId = item.optString("series_id")
            if (seriesId.isBlank()) continue
            val categoryId = item.optString("category_id")
            val group = categories[categoryId]?.ifBlank { "Other" } ?: "Other"
            val logo = item.optString("cover").takeIf { it.isNotBlank() }
                ?: item.optString("cover_big").takeIf { it.isNotBlank() }
            channels.add(
                Channel(
                    name = item.optString("name").ifBlank { "Series $seriesId" },
                    url = "",
                    logoUrl = logo,
                    group = group,
                    mediaType = MediaType.SERIES,
                    seriesId = seriesId
                )
            )
        }
        return channels.distinctBy { it.id }
    }

    private fun getJson(client: OkHttpClient, url: String): Any? {
        val response = client.newCall(
            Request.Builder()
                .url(url)
                .header("User-Agent", "Doma-IPTV/1.0")
                .build()
        ).execute()
        response.use {
            if (!it.isSuccessful) throw IllegalStateException("HTTP ${it.code}")
            val body = it.body?.string().orEmpty()
            if (body.isBlank()) throw IllegalStateException("Empty server response")
            val trimmed = body.trimStart().removePrefix("\uFEFF")
            return when (trimmed.firstOrNull()) {
                '[' -> JSONArray(trimmed)
                '{' -> JSONObject(trimmed)
                else -> throw IllegalStateException("Server returned an invalid response")
            }
        }
    }
}
