package com.domapro.iptv.model

import okhttp3.OkHttpClient
import okhttp3.Request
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

object XtreamLoader {
    fun loadCatalog(client: OkHttpClient, credentials: XtreamCredentials): XtreamCatalog {
        val baseUrl = credentials.baseUrl.trim().trimEnd('/')
        val common = "username=${credentials.username}&password=${credentials.password}"

        val liveCategories = getCategories(
            client,
            "$baseUrl/player_api.php?$common&action=get_live_categories"
        )
        val liveStreams = getArray(
            client,
            "$baseUrl/player_api.php?$common&action=get_live_streams"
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
            "$baseUrl/player_api.php?$common&action=get_vod_categories"
        )
        val movieStreams = getArray(
            client,
            "$baseUrl/player_api.php?$common&action=get_vod_streams"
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
            "$baseUrl/player_api.php?$common&action=get_series_categories"
        )
        val seriesStreams = getArray(
            client,
            "$baseUrl/player_api.php?$common&action=get_series"
        )
        val series = buildSeriesChannels(seriesStreams, seriesCategories)

        return XtreamCatalog(live, movies, series)
    }

    fun load(client: OkHttpClient, credentials: XtreamCredentials): List<Channel> =
        loadCatalog(client, credentials).live

    private fun getCategories(
        client: OkHttpClient,
        url: String
    ): Map<String, String> {
        val result = getJson(client, url) as? JSONArray ?: return emptyMap()
        val categories = mutableMapOf<String, String>()
        for (i in 0 until result.length()) {
            val item = result.getJSONObject(i)
            categories[item.optString("category_id")] =
                item.optString("category_name", "Other")
        }
        return categories
    }

    private fun getArray(client: OkHttpClient, url: String): JSONArray =
        getJson(client, url) as? JSONArray ?: JSONArray()

    private fun buildChannels(
        streams: JSONArray,
        categories: Map<String, String>,
        credentials: XtreamCredentials,
        baseUrl: String,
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
                .ifBlank { "mp4" }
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
                    url = "$baseUrl/$path/${credentials.username}/${credentials.password}/$streamId.$extension",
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

    fun load(client: OkHttpClient, credentials: XtreamCredentials): List<Channel> {
        val baseUrl = credentials.baseUrl.trim().trimEnd('/')
        val common = "username=${credentials.username}&password=${credentials.password}"
        val categoryJson = getJson(
            client,
            "$baseUrl/player_api.php?$common&action=get_live_categories"
        )
        val categories = mutableMapOf<String, String>()
        if (categoryJson is JSONArray) {
            for (i in 0 until categoryJson.length()) {
                val item = categoryJson.getJSONObject(i)
                val id = item.optString("category_id")
                categories[id] = item.optString("category_name", "Other")
            }
        }

        val streams = getJson(
            client,
            "$baseUrl/player_api.php?$common&action=get_live_streams"
        )
        if (streams !is JSONArray) return emptyList()

        val channels = mutableListOf<Channel>()
        for (i in 0 until streams.length()) {
            val item = streams.getJSONObject(i)
            val streamId = item.optString("stream_id")
            if (streamId.isBlank()) continue
            val extension = item.optString("container_extension")
                .trim()
                .trimStart('.')
                .ifBlank { "m3u8" }
            val name = item.optString("name").ifBlank {
                item.optString("stream_display_name").ifBlank { "Channel $streamId" }
            }
            val categoryId = item.optString("category_id")
            val group = categories[categoryId]?.ifBlank { "Other" } ?: "Other"
            val logo = item.optString("stream_icon").takeIf { it.isNotBlank() }
            channels.add(
                Channel(
                    name = name,
                    url = "$baseUrl/live/${credentials.username}/${credentials.password}/$streamId.$extension",
                    logoUrl = logo,
                    group = group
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
            if (body.isBlank()) return null
            val trimmed = body.trimStart()
            return when (trimmed.firstOrNull()) {
                '[' -> JSONArray(trimmed)
                '{' -> JSONObject(trimmed)
                else -> null
            }
        }
    }
}
