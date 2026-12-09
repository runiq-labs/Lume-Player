package com.runiqlabs.lume.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromStream
import java.io.File
import java.io.IOException
import java.net.URLEncoder

class Xtream(server: String, val user: String, val pass: String) {
    val base: String = server.trim().trimEnd('/').let {
        if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "http://$it"
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun api(action: String?, extra: String = ""): String {
        val sb = StringBuilder("$base/player_api.php?username=${enc(user)}&password=${enc(pass)}")
        if (action != null) sb.append("&action=").append(action)
        return sb.append(extra).toString()
    }

    suspend fun getJson(url: String): JsonElement = withContext(Dispatchers.IO) {
        Http.client.newCall(Http.request(url)).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            LumeJson.parseToJsonElement(r.body?.string() ?: "{}")
        }
    }

    /** Confere usuário e senha. Retorna null se deu certo, ou a mensagem de erro. */
    suspend fun auth(): String? = try {
        val ui = getJson(api(null)).obj()?.get("user_info").obj()
        when {
            ui == null -> "Servidor não respondeu como Xtream. Confira o endereço."
            ui.s("auth") == "1" || ui.s("auth") == "true" -> null
            else -> "Usuário ou senha incorretos."
        }
    } catch (e: Exception) {
        "Não consegui conectar ao servidor (${e.message ?: "erro"})."
    }

    suspend fun call(action: String, extra: String = ""): JsonElement = getJson(api(action, extra))

    /** Vencimento e status da assinatura. */
    suspend fun account(): Account? = runCatching {
        val ui = getJson(api(null)).obj()?.get("user_info").obj() ?: return null
        Account(
            expires = ui.s("exp_date")?.toLongOrNull()?.takeIf { it > 0 }?.times(1000),
            status = ui.s("status"),
            maxConnections = ui.i("max_connections"),
        )
    }.getOrNull()

    suspend fun download(action: String, out: File) = withContext(Dispatchers.IO) {
        Http.client.newCall(Http.request(api(action))).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val tmp = File(out.path + ".tmp")
            r.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it, 64 * 1024) } }
            if (!tmp.renameTo(out)) {
                out.delete(); tmp.renameTo(out)
            }
        }
    }

    fun movieUrl(id: String, ext: String) = "$base/movie/$user/$pass/$id.${ext.ifBlank { "mp4" }}"
    fun episodeUrl(id: String, ext: String) = "$base/series/$user/$pass/$id.${ext.ifBlank { "mp4" }}"
    fun liveUrl(id: String, ts: Boolean) = "$base/live/$user/$pass/$id.${if (ts) "ts" else "m3u8"}"
}

// ---------- Formato cru que vem do servidor ----------
@Serializable
data class RawCat(
    @SerialName("category_id") val id: String? = null,
    @SerialName("category_name") val name: String? = null,
)

@Serializable
data class RawVod(
    @SerialName("stream_id") val streamId: String? = null,
    val name: String? = null,
    @SerialName("stream_icon") val icon: String? = null,
    val added: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("container_extension") val ext: String? = null,
    val tmdb: String? = null,
    val year: String? = null,
    val rating: String? = null,
    @SerialName("rating_5based") val rating5: String? = null,
)

@Serializable
data class RawSeries(
    @SerialName("series_id") val seriesId: String? = null,
    val name: String? = null,
    val cover: String? = null,
    val plot: String? = null,
    val releaseDate: String? = null,
    @SerialName("release_date") val releaseDate2: String? = null,
    @SerialName("last_modified") val lastModified: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    val tmdb: String? = null,
    val year: String? = null,
    val rating: String? = null,
    @SerialName("rating_5based") val rating5: String? = null,
)

@Serializable
data class RawLive(
    val num: String? = null,
    @SerialName("stream_id") val streamId: String? = null,
    val name: String? = null,
    @SerialName("stream_icon") val icon: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
)

data class Account(val expires: Long?, val status: String?, val maxConnections: Int?) {
    val daysLeft: Long? get() = expires?.let { Math.floorDiv(it - System.currentTimeMillis(), 86_400_000L) }
    val expired: Boolean
        get() = (daysLeft ?: 0) < 0 || status?.lowercase() in setOf("expired", "disabled", "banned")
    val dateText: String?
        get() = expires?.let { java.text.SimpleDateFormat("dd/MM", java.util.Locale("pt", "BR")).format(java.util.Date(it)) }
}

object AccountState {
    val info = MutableStateFlow<Account?>(null)
}

data class CatEntry(val id: String, val label: String, val count: Int)

data class Lib(
    val ready: Boolean = false,
    val refreshing: Boolean = false,
    val message: String = "Preparando…",
    val error: String? = null,
    val movies: List<Movie> = emptyList(),          // mais novos primeiro
    val moviesByCat: Map<String, List<Movie>> = emptyMap(),
    val movieCats: List<CatEntry> = emptyList(),
    val moviesByYear: Map<Int, List<Movie>> = emptyMap(),
    val series: List<Series> = emptyList(),
    val seriesByCat: Map<String, List<Series>> = emptyMap(),
    val seriesCats: List<CatEntry> = emptyList(),
    val seriesByYear: Map<Int, List<Series>> = emptyMap(),
    val channels: List<Channel> = emptyList(),
    val channelsByCat: Map<String, List<Channel>> = emptyMap(),
    val liveCats: List<CatEntry> = emptyList(),
) {
    val launches: List<Movie> by lazy {
        val cy = Catalog.currentYear
        val now = moviesByYear[cy].orEmpty()
        if (now.size >= 40) now else now + moviesByYear[cy - 1].orEmpty()
    }
    val newSeries: List<Series> by lazy { series.sortedByDescending { it.updated } }
}

data class VodInfo(val plot: String?, val genre: String?, val duration: String?, val backdrop: String?, val cast: String?, val rating: String? = null)
data class SeriesInfo(val plot: String?, val backdrop: String?, val seasons: Map<Int, List<Episode>>)

@OptIn(ExperimentalSerializationApi::class)
object Library {
    val state = MutableStateFlow(Lib())
    private lateinit var base: File
    private val dir: File get() = File(base, "slot${Prefs.slot}").apply { mkdirs() }
    private val seriesCache = HashMap<String, SeriesInfo>()

    fun init(ctx: Context) {
        base = File(ctx.filesDir, "lists").apply { mkdirs() }
        // arquivos da versão antiga vão para a lista principal
        val s1 = File(base, "slot1").apply { mkdirs() }
        base.listFiles()?.filter { it.isFile }?.forEach { it.renameTo(File(s1, it.name)) }
    }

    fun reset() {
        seriesCache.clear()
        state.value = Lib()
    }

    fun hasCache() = File(dir, "vod.json").exists() || File(dir, "live.json").exists()

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
        seriesCache.clear()
        state.value = Lib()
    }

    /** Abre na hora o que já está salvo no aparelho. */
    suspend fun loadCache() {
        if (!hasCache()) return
        val lib = withContext(Dispatchers.Default) { runCatching { build() }.getOrNull() }
        if (lib != null) state.value = lib
    }

    /** Baixa as listas de novo em segundo plano. */
    suspend fun refresh(x: Xtream) {
        val steps = listOf(
            Triple("get_vod_categories", "vod_cats.json", "Baixando categorias de filmes…"),
            Triple("get_vod_streams", "vod.json", "Baixando filmes…"),
            Triple("get_series_categories", "series_cats.json", "Baixando categorias de séries…"),
            Triple("get_series", "series.json", "Baixando séries…"),
            Triple("get_live_categories", "live_cats.json", "Baixando categorias de canais…"),
            Triple("get_live_streams", "live.json", "Baixando canais…"),
        )
        state.update { it.copy(refreshing = true, error = null) }
        try {
            for ((action, file, msg) in steps) {
                state.update { it.copy(message = msg) }
                x.download(action, File(dir, file))
            }
            state.update { it.copy(message = "Organizando tudo…") }
            val lib = withContext(Dispatchers.Default) { build() }
            seriesCache.clear()
            state.value = lib.copy(refreshing = false)
            Prefs.lastRefresh = System.currentTimeMillis()
        } catch (e: Exception) {
            state.update {
                it.copy(
                    refreshing = false,
                    error = if (it.ready) null else "Não consegui baixar a lista (${e.message ?: "erro"}).",
                )
            }
        }
    }

    private inline fun <reified T> read(name: String): List<T> = runCatching {
        File(dir, name).inputStream().buffered(64 * 1024).use { LumeJson.decodeFromStream<List<T>>(it) }
    }.getOrDefault(emptyList())

    private fun build(): Lib {
        // Filmes
        val vodCats = read<RawCat>("vod_cats.json").mapNotNull { c -> c.id?.let { Category(it, Catalog.cleanCategory(c.name ?: "")) } }
        val vodCatName = vodCats.associate { it.id to it.name }
        val allMovies = read<RawVod>("vod.json").mapNotNull { r ->
            val id = r.streamId ?: return@mapNotNull null
            val name = r.name ?: return@mapNotNull null
            val title = Catalog.cleanTitle(name)
            Movie(
                id = id,
                title = title,
                year = Catalog.year(name, r.year),
                icon = r.icon?.takeIf { it.startsWith("http") },
                added = r.added?.toLongOrNull() ?: 0L,
                ext = r.ext ?: "mp4",
                categoryId = r.categoryId,
                tmdbId = r.tmdb?.takeIf { it.toLongOrNull() != null && it != "0" },
                lang = Catalog.lang(name, vodCatName[r.categoryId]),
                sortKey = Catalog.norm(title),
                rating = Catalog.rating(r.rating, r.rating5),
                quality = Catalog.quality(name),
            )
        }.sortedByDescending { it.added }
        // O mesmo filme em várias versões (DUB, LEG, 4K…) vira uma capa só
        val groups = LinkedHashMap<String, MutableList<Movie>>()
        for (m in allMovies) groups.getOrPut("${m.sortKey}|${m.year ?: ""}") { ArrayList(2) }.add(m)
        val movies = groups.values.map { g ->
            if (g.size == 1) g[0] else {
                val main = g.firstOrNull { it.lang == Lang.DUB } ?: g[0]
                main.copy(
                    versions = g.filter { it !== main },
                    rating = main.rating ?: g.firstNotNullOfOrNull { it.rating },
                    tmdbId = main.tmdbId ?: g.firstNotNullOfOrNull { it.tmdbId },
                    added = g.maxOf { it.added },
                )
            }
        }.sortedByDescending { it.added }
        val moviesByCat = HashMap<String, MutableList<Movie>>()
        for (m in movies) {
            val cats = (listOf(m.categoryId) + m.versions.map { it.categoryId }).map { it ?: "" }.distinct()
            for (c in cats) moviesByCat.getOrPut(c) { ArrayList() }.add(m)
        }

        // Séries
        val serCats = read<RawCat>("series_cats.json").mapNotNull { c -> c.id?.let { Category(it, Catalog.cleanCategory(c.name ?: "")) } }
        val serCatName = serCats.associate { it.id to it.name }
        val series = read<RawSeries>("series.json").mapNotNull { r ->
            val id = r.seriesId ?: return@mapNotNull null
            val name = r.name ?: return@mapNotNull null
            val title = Catalog.cleanTitle(name)
            Series(
                id = id,
                title = title,
                year = Catalog.year(name, r.year, r.releaseDate, r.releaseDate2),
                cover = r.cover?.takeIf { it.startsWith("http") },
                updated = r.lastModified?.toLongOrNull() ?: 0L,
                categoryId = r.categoryId,
                tmdbId = r.tmdb?.takeIf { it.toLongOrNull() != null && it != "0" },
                lang = Catalog.lang(name, serCatName[r.categoryId]),
                plot = r.plot,
                sortKey = Catalog.norm(title),
                rating = Catalog.rating(r.rating, r.rating5),
            )
        }.sortedByDescending { it.updated }
        val seriesByCat = series.groupBy { it.categoryId ?: "" }

        // Canais
        val liveCats = read<RawCat>("live_cats.json").mapNotNull { c -> c.id?.let { Category(it, Catalog.cleanCategory(c.name ?: "")) } }
        val channels = read<RawLive>("live.json").mapNotNull { r ->
            val id = r.streamId ?: return@mapNotNull null
            val name = r.name?.trim() ?: return@mapNotNull null
            Channel(id, name, r.icon?.takeIf { it.startsWith("http") }, r.num?.toDoubleOrNull()?.toInt() ?: 0, r.categoryId, Catalog.norm(name))
        }
        val channelsByCat = channels.groupBy { it.categoryId ?: "" }

        return Lib(
            ready = true,
            message = "",
            movies = movies,
            moviesByCat = moviesByCat,
            movieCats = vodCats.map { CatEntry(it.id, it.name, moviesByCat[it.id]?.size ?: 0) }.filter { it.count > 0 },
            moviesByYear = movies.filter { it.year != null }.groupBy { it.year!! },
            series = series,
            seriesByCat = seriesByCat,
            seriesCats = serCats.map { CatEntry(it.id, it.name, seriesByCat[it.id]?.size ?: 0) }.filter { it.count > 0 },
            seriesByYear = series.filter { it.year != null }.groupBy { it.year!! },
            channels = channels,
            channelsByCat = channelsByCat,
            liveCats = liveCats.map { CatEntry(it.id, it.name, channelsByCat[it.id]?.size ?: 0) }.filter { it.count > 0 },
        )
    }

    fun movie(id: String): Movie? = state.value.movies.firstOrNull { it.id == id || it.versions.any { v -> v.id == id } }
    fun series(id: String): Series? = state.value.series.firstOrNull { it.id == id }

    suspend fun vodInfo(x: Xtream, id: String): VodInfo? = runCatching {
        val root = x.call("get_vod_info", "&vod_id=$id").obj()
        val info = root?.get("info").obj() ?: return@runCatching null
        val backdrop = info["backdrop_path"].arr()?.firstOrNull()?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            ?: info.s("backdrop_path")
        VodInfo(
            plot = info.s("plot") ?: info.s("description"),
            genre = info.s("genre"),
            duration = info.s("duration"),
            backdrop = backdrop?.takeIf { it.startsWith("http") },
            cast = info.s("cast") ?: info.s("actors"),
            rating = info.s("rating")?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }?.let { String.format(java.util.Locale.US, "%.1f", it) },
        )
    }.getOrNull()

    suspend fun seriesInfo(x: Xtream, id: String): SeriesInfo? {
        seriesCache[id]?.let { return it }
        return runCatching {
            val root = x.call("get_series_info", "&series_id=$id").obj() ?: return null
            val info = root["info"].obj()
            val eps = ArrayList<Episode>()
            fun addEp(el: JsonElement, seasonHint: Int) {
                val o = el.obj() ?: return
                val epId = o.s("id") ?: return
                val epInfo = o["info"].obj()
                val season = o.i("season") ?: seasonHint
                val num = o.i("episode_num") ?: (eps.count { it.season == season } + 1)
                eps += Episode(
                    id = epId,
                    title = o.s("title")?.let { Catalog.cleanTitle(it) } ?: "Episódio $num",
                    season = season,
                    number = num,
                    ext = o.s("container_extension") ?: "mp4",
                    image = epInfo?.s("movie_image")?.takeIf { it.startsWith("http") },
                    plot = epInfo?.s("plot"),
                    durationSecs = epInfo?.i("duration_secs"),
                )
            }
            when (val e = root["episodes"]) {
                is JsonObject -> e.forEach { (k, v) -> v.arr()?.forEach { addEp(it, k.toIntOrNull() ?: 1) } }
                is kotlinx.serialization.json.JsonArray -> e.forEachIndexed { idx, v ->
                    val a = v.arr()
                    if (a != null) a.forEach { addEp(it, idx + 1) } else addEp(v, 1)
                }
                else -> {}
            }
            val backdrop = info?.get("backdrop_path").arr()?.firstOrNull()
                ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            SeriesInfo(
                plot = info?.s("plot"),
                backdrop = backdrop?.takeIf { it.startsWith("http") },
                seasons = eps.sortedWith(compareBy({ it.season }, { it.number })).groupBy { it.season },
            ).also { seriesCache[id] = it }
        }.getOrNull()
    }

    suspend fun nextEpisode(x: Xtream, seriesId: String, season: Int, number: Int): Episode? {
        val info = seriesInfo(x, seriesId) ?: return null
        val all = info.seasons.values.flatten()
        val i = all.indexOfFirst { it.season == season && it.number == number }
        return if (i >= 0) all.getOrNull(i + 1) else null
    }
}
