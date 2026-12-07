package com.runiqlabs.lume.data

import android.content.Context
import com.runiqlabs.lume.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class TmdbInfo(val poster: String?, val backdrop: String?, val overview: String?, val rating: String?)

/** Capas oficiais e atualizadas (themoviedb.org). Sem chave, usa as capas da lista. */
object Tmdb {
    private const val API = "https://api.themoviedb.org/3"
    private val cache = ConcurrentHashMap<String, String>()   // chave -> caminho da capa ("" = não achou)
    private val sem = Semaphore(4)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var file: File
    @Volatile private var saving = false
    @Volatile private var broken = false

    val key: String get() = Prefs.tmdbKey.ifBlank { BuildConfig.TMDB_KEY }
    val enabled: Boolean get() = key.isNotBlank() && !broken

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "tmdb.json")
        runCatching {
            cache.putAll(LumeJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), file.readText()))
        }
    }

    fun img(path: String, size: String = "w342") = "https://image.tmdb.org/t/p/$size$path"

    private fun cacheKey(kind: String, tmdbId: String?, title: String, year: Int?, norm: String? = null) =
        if (tmdbId != null) "$kind:$tmdbId" else "$kind:${norm ?: Catalog.norm(title)}:${year ?: ""}"

    /** null = ainda não sei; "" = não tem; senão a URL da capa. */
    // valor guardado: "caminho_da_capa|nota"
    fun cached(kind: String, tmdbId: String?, title: String, year: Int?, norm: String? = null): String? =
        cache[cacheKey(kind, tmdbId, title, year, norm)]?.substringBefore('|')?.let { if (it.isEmpty()) "" else img(it) }

    fun cachedRating(kind: String, tmdbId: String?, title: String, year: Int?, norm: String? = null): String? =
        cache[cacheKey(kind, tmdbId, title, year, norm)]?.substringAfter('|', "")?.takeIf { it.isNotBlank() }

    suspend fun poster(kind: String, tmdbId: String?, title: String, year: Int?, norm: String? = null): String? {
        if (!enabled) return null
        val k = cacheKey(kind, tmdbId, title, year, norm)
        cache[k]?.substringBefore('|')?.let { return if (it.isEmpty()) null else img(it) }
        return sem.withPermit {
            cache[k]?.substringBefore('|')?.let { return@withPermit if (it.isEmpty()) null else img(it) }
            val o = runCatching { find(kind, tmdbId, title, year) }.getOrElse { return@withPermit null }
            val path = o?.s("poster_path") ?: ""
            val rating = o?.s("vote_average")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: ""
            cache[k] = "$path|$rating"
            save()
            if (path.isEmpty()) null else img(path)
        }
    }

    suspend fun info(kind: String, tmdbId: String?, title: String, year: Int?): TmdbInfo? {
        if (!enabled) return null
        val o = runCatching { find(kind, tmdbId, title, year) }.getOrNull() ?: return null
        return TmdbInfo(
            poster = o.s("poster_path")?.let { img(it, "w500") },
            backdrop = o.s("backdrop_path")?.let { img(it, "w1280") },
            overview = o.s("overview"),
            rating = o.s("vote_average")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { String.format("%.1f", it) },
        )
    }

    data class Ref(val kind: String, val id: String, val title: String, val year: Int?)

    private fun ref(kind: String, o: JsonObject): Ref? {
        val id = o.s("id") ?: return null
        val title = o.s("title") ?: o.s("name") ?: return null
        val year = (o.s("release_date") ?: o.s("first_air_date"))?.take(4)?.toIntOrNull()
        return Ref(kind, id, title, year)
    }

    /** Continuação da saga primeiro, depois recomendados e parecidos. */
    suspend fun related(kind: String, tmdbId: String?, title: String, year: Int?): List<Ref> {
        if (!enabled) return emptyList()
        return runCatching {
            val base = find(kind, tmdbId, title, year) ?: return emptyList()
            val id = base.s("id") ?: return emptyList()
            val det = get("$API/$kind/$id?api_key=$key&language=pt-BR&append_to_response=recommendations,similar") ?: return emptyList()
            val out = ArrayList<Ref>()
            if (kind == "movie") {
                det["belongs_to_collection"].obj()?.s("id")?.let { cid ->
                    val parts = get("$API/collection/$cid?api_key=$key&language=pt-BR")?.get("parts").arr()
                        ?.mapNotNull { it.obj()?.let { o -> ref("movie", o) } }
                        ?.sortedBy { it.year ?: 9999 }.orEmpty()
                    val i = parts.indexOfFirst { it.id == id }
                    // primeiro o que vem depois deste filme, depois os anteriores
                    out += if (i >= 0) parts.drop(i + 1) + parts.take(i) else parts.filter { it.id != id }
                }
            }
            det["recommendations"].obj()?.get("results").arr()?.mapNotNull { it.obj()?.let { o -> ref(kind, o) } }?.let { out += it }
            det["similar"].obj()?.get("results").arr()?.mapNotNull { it.obj()?.let { o -> ref(kind, o) } }?.let { out += it }
            out.filter { it.id != id }.distinctBy { it.id }
        }.getOrDefault(emptyList())
    }

    private suspend fun get(url: String): JsonObject? = withContext(Dispatchers.IO) {
        Http.client.newCall(Http.request(url)).execute().use { r ->
            if (r.code == 401) { broken = true; throw IOException("chave TMDB inválida") }
            if (r.code == 404) return@use null
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            LumeJson.parseToJsonElement(r.body?.string() ?: "{}").obj()
        }
    }

    private suspend fun find(kind: String, tmdbId: String?, title: String, year: Int?): JsonObject? {
        val base = "api_key=$key&language=pt-BR"
        if (tmdbId != null) {
            get("$API/$kind/$tmdbId?$base")?.let { if (it.s("poster_path") != null) return it }
        }
        val q = URLEncoder.encode(title, "UTF-8")
        val yearParam = if (kind == "tv") "first_air_date_year" else "year"
        if (year != null) {
            get("$API/search/$kind?$base&query=$q&$yearParam=$year")?.get("results").arr()?.firstOrNull()?.obj()?.let { return it }
        }
        return get("$API/search/$kind?$base&query=$q")?.get("results").arr()?.firstOrNull()?.obj()
    }

    private fun save() {
        if (saving) return
        saving = true
        scope.launch {
            delay(3000)
            saving = false
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(LumeJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), HashMap(cache)))
                tmp.renameTo(file)
            }
        }
    }
}
