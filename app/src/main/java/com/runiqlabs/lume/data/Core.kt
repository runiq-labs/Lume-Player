package com.runiqlabs.lume.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.Normalizer
import java.util.Calendar
import java.util.concurrent.TimeUnit

object Http {
    const val UA = "LumePlayer/1.0 (Android TV)"
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun request(url: String): Request = Request.Builder().url(url).header("User-Agent", UA).build()
}

val LumeJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
}

object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("lume", Context.MODE_PRIVATE)
    }

    private fun str(k: String) = sp.getString(k, "") ?: ""
    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()

    /** 1 = lista principal, 2 = lista reserva */
    var slot: Int
        get() = sp.getInt("slot", 1)
        set(v) = sp.edit().putInt("slot", v).apply()
    private fun k(base: String, s: Int = slot) = if (s == 1) base else "$base$s"

    var server: String get() = str(k("server")); set(v) = put(k("server"), v)
    var user: String get() = str(k("user")); set(v) = put(k("user"), v)
    var pass: String get() = str(k("pass")); set(v) = put(k("pass"), v)

    /** Quando a lista desta conta foi baixada pela última vez (para não baixar toda vez que abre). */
    var lastRefresh: Long
        get() = sp.getLong(k("lastRefresh"), 0L)
        set(v) = sp.edit().putLong(k("lastRefresh"), v).apply()

    fun serverOf(s: Int) = str(k("server", s))
    fun hasSlot(s: Int) = str(k("server", s)).isNotBlank() && str(k("user", s)).isNotBlank()
    fun saveCreds(s: Int, server: String, user: String, pass: String) {
        sp.edit().putString(k("server", s), server).putString(k("user", s), user).putString(k("pass", s), pass).apply()
    }
    fun removeSlot(s: Int) {
        sp.edit().remove(k("server", s)).remove(k("user", s)).remove(k("pass", s)).apply()
    }
    var tmdbKey: String get() = str("tmdb"); set(v) = put("tmdb", v)
    var liveTs: Boolean
        get() = sp.getBoolean("liveTs", false)
        set(v) = sp.edit().putBoolean("liveTs", v).apply()

    // Áudio e legendas: o app lembra a última escolha
    var audioLang: String get() = str("audioLang"); set(v) = put("audioLang", v)
    var subLang: String get() = str("subLang"); set(v) = put("subLang", v)   // "" = só forçadas
    var subSize: Int
        get() = sp.getInt("subSize", 1)
        set(v) = sp.edit().putInt("subSize", v).apply()
    var subBg: Boolean
        get() = sp.getBoolean("subBg", true)
        set(v) = sp.edit().putBoolean("subBg", v).apply()

    val loggedIn get() = server.isNotBlank() && user.isNotBlank() && pass.isNotBlank()

    /** Sai da lista em uso; se houver a outra, passa a usar ela. */
    fun logout() {
        val cur = slot
        removeSlot(cur)
        val other = if (cur == 1) 2 else 1
        if (hasSlot(other)) slot = other
    }
}

object Session {
    var x: Xtream? = null
    fun open(): Xtream = Xtream(Prefs.server, Prefs.user, Prefs.pass).also { x = it }
}

// ---------- Ajudantes de JSON (os painéis Xtream misturam número e texto) ----------
fun JsonElement?.obj(): JsonObject? = this as? JsonObject
fun JsonElement?.arr(): JsonArray? = this as? JsonArray
fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
fun JsonObject.i(k: String): Int? = s(k)?.toDoubleOrNull()?.toInt()

// ---------- Modelos ----------
enum class Lang { DUB, LEG }

data class Category(val id: String, val name: String)

data class Movie(
    val id: String,
    val title: String,
    val year: Int?,
    val icon: String?,
    val added: Long,
    val ext: String,
    val categoryId: String?,
    val tmdbId: String?,
    val lang: Lang?,
    val sortKey: String,
    val rating: Double? = null,
    val quality: String? = null,          // 4K, FHD, HD... tirado do nome
    val versions: List<Movie> = emptyList(), // o mesmo filme em outras versões (LEG, 4K...)
) {
    val key get() = "m:$id"
    val ratingText get() = rating?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.1f", it) }
}

data class Series(
    val id: String,
    val title: String,
    val year: Int?,
    val cover: String?,
    val updated: Long,
    val categoryId: String?,
    val tmdbId: String?,
    val lang: Lang?,
    val plot: String?,
    val sortKey: String,
    val rating: Double? = null,
) {
    val key get() = "s:$id"
    val ratingText get() = rating?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.1f", it) }
}

data class Channel(
    val id: String,
    val name: String,
    val logo: String?,
    val num: Int,
    val categoryId: String?,
    val sortKey: String,
)

data class Episode(
    val id: String,
    val title: String,
    val season: Int,
    val number: Int,
    val ext: String,
    val image: String?,
    val plot: String?,
    val durationSecs: Int?,
)

// ---------- Regras de organização (ano, dublado/legendado, título limpo) ----------
object Catalog {
    val currentYear: Int = Calendar.getInstance().get(Calendar.YEAR)

    private val yearInParens = Regex("""[(\[]\s*((?:19|20)\d{2})\s*[)\]]""")
    private val yearAtEnd = Regex("""(?:^|[\s\-–|])((?:19|20)\d{2})\s*$""")
    private val legRx = Regex("""\[L]|\(L\)|\bLEG\b|LEGENDAD""")
    private val dubRx = Regex("""\[D]|\(D\)|\bDUB\b|DUBLAD|\bDUAL\b|NACIONAL""")
    private val junk = Regex(
        """\[[^\]]*]|\((?:19|20)\d{2}\)|\((?:L|D|LEG|DUB)\)|\b(?:LEGENDADO|DUBLADO|LEG|DUB|DUAL|4K|UHD|FHD|HD|SD|H265|HEVC)\b""",
        RegexOption.IGNORE_CASE
    )
    private val catPrefix = Regex("""^\s*(?:filmes?|movies?|vod|s[eé]ries?|canais|tv|live)\s*[|:\-–]+\s*""", RegexOption.IGNORE_CASE)
    private val marks = Regex("""\p{Mn}+""")

    fun year(name: String, vararg fields: String?): Int? {
        for (f in fields) {
            val y = f?.trim()?.take(4)?.toIntOrNull()
            if (y != null && y in 1900..(currentYear + 1)) return y
        }
        yearInParens.findAll(name).lastOrNull()?.let { return it.groupValues[1].toInt() }
        yearAtEnd.find(name)?.let { return it.groupValues[1].toInt() }
        return null
    }

    fun lang(name: String, catName: String?): Lang? {
        val up = name.uppercase()
        val cat = catName?.uppercase() ?: ""
        return when {
            legRx.containsMatchIn(up) || cat.contains("LEGENDAD") -> Lang.LEG
            dubRx.containsMatchIn(up) || cat.contains("DUBLAD") -> Lang.DUB
            else -> null
        }
    }

    fun cleanTitle(name: String): String {
        var t = junk.replace(name, " ")
        t = yearAtEnd.replace(t, " ")
        t = t.replace(Regex("""\s{2,}"""), " ").trim().trim('-', '|', '–', ':', ' ')
        return t.ifBlank { name.trim() }
    }

    private val qualityRx = Regex("""\b(4K|UHD|2160P|FHD|1080P|HD|720P|SD|HEVC|H265)\b""", RegexOption.IGNORE_CASE)

    fun quality(name: String): String? = qualityRx.find(name)?.value?.uppercase()?.let {
        when (it) { "UHD", "2160P" -> "4K"; "1080P" -> "FHD"; "720P" -> "HD"; "H265" -> "HEVC"; else -> it }
    }

    /** Nota de 0 a 10 (algumas listas mandam de 0 a 5). */
    fun rating(r10: String?, r5: String?): Double? {
        r10?.toDoubleOrNull()?.takeIf { it > 0 && it <= 10 }?.let { return it }
        return r5?.toDoubleOrNull()?.takeIf { it > 0 && it <= 5 }?.let { it * 2 }
    }

    fun cleanCategory(name: String): String = catPrefix.replace(name, "").trim().ifBlank { name.trim() }

    fun norm(s: String): String =
        marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase().trim()
}
