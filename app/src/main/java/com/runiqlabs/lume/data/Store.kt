package com.runiqlabs.lume.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class Progress(
    val key: String,          // m:<id> ou e:<id>
    val group: String,        // m:<id> ou s:<seriesId> (uma entrada por série)
    val kind: String,         // movie | episode
    val streamId: String,
    val ext: String,
    val title: String,
    val subtitle: String = "",
    val poster: String? = null,
    val position: Long = 0,
    val duration: Long = 0,
    val updatedAt: Long = 0,
    val seriesId: String? = null,
    val season: Int = 0,
    val episode: Int = 0,
) {
    val finished get() = duration > 0 && position >= duration * 0.93
    val fraction get() = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
}

@Serializable
data class Fav(val key: String, val kind: String, val id: String, val title: String, val poster: String? = null)

@Serializable
data class Intro(val start: Long, val end: Long)

@Serializable
data class StoreData(
    val progress: List<Progress> = emptyList(),
    val favs: List<Fav> = emptyList(),
    val hidden: List<String> = emptyList(),   // grupos tirados do Continue assistindo
    val intros: Map<String, Intro> = emptyMap(), // abertura de cada série (para "Pular abertura")
)

/** Guarda no aparelho: onde você parou e seus favoritos. */
object Store {
    val data = MutableStateFlow(StoreData())
    private lateinit var file: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var saving = false

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "store.json")
        runCatching { data.value = LumeJson.decodeFromString(StoreData.serializer(), file.readText()) }
    }

    private fun save() {
        if (saving) return
        saving = true
        scope.launch {
            delay(800)
            saving = false
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(LumeJson.encodeToString(StoreData.serializer(), data.value))
                tmp.renameTo(file)
            }
        }
    }

    fun progress(key: String): Progress? = data.value.progress.firstOrNull { it.key == key }

    fun putProgress(p: Progress) {
        val list = data.value.progress.filter { it.key != p.key }
        data.value = data.value.copy(progress = (listOf(p) + list).take(400), hidden = data.value.hidden - p.group)
        save()
    }

    /** Tira do Continue assistindo sem apagar o que já foi visto. */
    fun hideFromContinue(group: String) {
        data.value = data.value.copy(hidden = (data.value.hidden - group) + group)
        save()
    }

    fun markMovieWatched(id: String, ext: String, title: String, poster: String?) {
        putProgress(Progress("m:$id", "m:$id", "movie", id, ext, title, "", poster, 1, 1, System.currentTimeMillis()))
    }

    fun removeGroup(group: String) {
        data.value = data.value.copy(progress = data.value.progress.filter { it.group != group })
        save()
    }

    fun clearProgress() {
        data.value = data.value.copy(progress = emptyList(), hidden = emptyList())
        save()
    }

    /** Uma entrada por filme ou série, a mais recente primeiro. */
    fun continueList(d: StoreData = data.value): List<Progress> =
        d.progress.filter { it.group !in d.hidden }.groupBy { it.group }
            .map { (_, v) -> v.maxBy { it.updatedAt } }
            .filter { (it.kind == "episode") || (!it.finished && it.position >= 30_000) }
            .sortedByDescending { it.updatedAt }
            .take(24)

    fun intro(seriesId: String): Intro? = data.value.intros[seriesId]

    fun setIntro(seriesId: String, start: Long, end: Long) {
        data.value = data.value.copy(intros = data.value.intros + (seriesId to Intro(start, end)))
        save()
    }

    fun isFav(key: String) = data.value.favs.any { it.key == key }

    fun toggleFav(f: Fav) {
        val favs = data.value.favs
        data.value = data.value.copy(favs = if (favs.any { it.key == f.key }) favs.filter { it.key != f.key } else listOf(f) + favs)
        save()
    }
}
