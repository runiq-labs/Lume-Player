package com.runiqlabs.lume.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.runiqlabs.lume.data.*
import kotlinx.coroutines.delay

@Composable
private fun Backdrop(url: String?) {
    Box(Modifier.fillMaxSize()) {
        if (url != null) {
            Poster(url, "", Modifier.fillMaxSize(), 1280, 720)
            Box(Modifier.fillMaxSize().background(Color(0xD90B0F17)))
        }
    }
}

// ---------------- Filme ----------------
@Composable
fun MovieDetailScreen(m: Movie, nav: Nav) {
    val store by Store.data.collectAsState()
    val allVersions = remember(m) { listOf(m) + m.versions }
    var chosen by remember { mutableStateOf(m) }
    val versionKeys = remember(m) { allVersions.map { it.key }.toSet() }
    val prog = store.progress.filter { it.key in versionKeys }.maxByOrNull { it.updatedAt }
    val isFav = store.favs.any { it.key == m.key }
    var info by remember { mutableStateOf<VodInfo?>(null) }
    var tmdb by remember { mutableStateOf<TmdbInfo?>(null) }
    val poster = rememberPoster("movie", m.tmdbId, m.title, m.year, m.icon, m.sortKey)
    val first = remember { FocusRequester() }

    LaunchedEffect(m.id) {
        Session.x?.let { info = Library.vodInfo(it, m.id) }
    }
    LaunchedEffect(m.id) { tmdb = Tmdb.info("movie", m.tmdbId, m.title, m.year) }
    LaunchedEffect(Unit) { delay(100); if (FocusMemory.pending == null) runCatching { first.requestFocus() } }

    fun play(from: Long) {
        // continuar sempre na versão em que você parou
        val v = if (from > 0 && prog != null) allVersions.firstOrNull { it.id == prog.streamId } ?: chosen else chosen
        nav.go(Route.Play(PlayRequest(listOf(PlayItem("movie", v.id, v.ext, m.title, poster = poster, startAt = from)))))
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(tmdb?.backdrop ?: info?.backdrop)
        Row(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(200.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp)).border(1.dp, C.Border, RoundedCornerShape(14.dp))) {
                Poster(tmdb?.poster ?: poster, m.title, Modifier.fillMaxSize(), 400, 600)
            }
            Spacer(Modifier.width(36.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                T(m.title, 32, weight = FontWeight.SemiBold, maxLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    m.year?.let { T(it.toString(), 14, C.Muted) }
                    info?.genre?.let { T(it, 14, C.Muted) }
                    info?.duration?.let { T(it, 14, C.Muted) }
                    (tmdb?.rating ?: m.ratingText ?: info?.rating)?.let { T("★ $it", 14, C.Amber, FontWeight.SemiBold) }
                    m.lang?.let { LangBadge(it) }
                }
                val plot = tmdb?.overview?.takeIf { it.isNotBlank() } ?: info?.plot
                if (plot != null) T(plot, 15, C.Text.copy(alpha = 0.85f), maxLines = 6)
                info?.cast?.let { T("Elenco: $it", 12, C.Dim, maxLines = 2) }
                if (allVersions.size > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        T("Versão:", 13, C.Muted)
                        allVersions.forEach { v ->
                            val label = listOfNotNull(
                                when (v.lang) { Lang.DUB -> "Dublado"; Lang.LEG -> "Legendado"; null -> null },
                                v.quality,
                            ).joinToString(" · ").ifBlank { "Versão ${allVersions.indexOf(v) + 1}" }
                            Pill(label, onClick = { chosen = v }, selected = chosen.id == v.id)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (prog != null && !prog.finished && prog.position > 30_000) {
                        Pill("Continuar de ${fmtTime(prog.position)}", onClick = { play(prog.position) }, primary = true, focusRequester = first, focusKey = "md:play", icon = { PlayIcon(it) })
                        Pill("Do início", onClick = { play(0) }, focusKey = "md:start")
                    } else {
                        Pill("Assistir", onClick = { play(0) }, primary = true, focusRequester = first, focusKey = "md:play", icon = { PlayIcon(it) })
                    }
                    Pill(if (isFav) "★ Favorito" else "☆ Favoritar", onClick = {
                        Store.toggleFav(Fav(m.key, "movie", m.id, m.title, poster))
                    }, selected = isFav)
                }
            }
        }
    }
}

// ---------------- Série ----------------
@Composable
fun SeriesDetailScreen(s: Series, focusEpisode: String?, nav: Nav) {
    val store by Store.data.collectAsState()
    val isFav = store.favs.any { it.key == s.key }
    var info by remember { mutableStateOf<SeriesInfo?>(null) }
    var loading by remember { mutableStateOf(true) }
    var tmdb by remember { mutableStateOf<TmdbInfo?>(null) }
    val poster = rememberPoster("tv", s.tmdbId, s.title, s.year, s.cover)
    val last = store.progress.filter { it.group == s.key }.maxByOrNull { it.updatedAt }
    var season by rememberSaveable { mutableIntStateOf(last?.season ?: -1) }
    val first = remember { FocusRequester() }

    LaunchedEffect(s.id) {
        Session.x?.let { info = Library.seriesInfo(it, s.id) }
        loading = false
        if (season == -1 || info?.seasons?.containsKey(season) != true) season = info?.seasons?.keys?.firstOrNull() ?: 1
    }
    LaunchedEffect(s.id) { tmdb = Tmdb.info("tv", s.tmdbId, s.title, s.year) }
    LaunchedEffect(loading) { if (!loading) { delay(100); if (FocusMemory.pending == null) runCatching { first.requestFocus() } } }

    fun playEp(e: Episode, from: Long = 0) {
        nav.go(
            Route.Play(
                PlayRequest(listOf(PlayItem("episode", e.id, e.ext, s.title, "T${e.season} · E${e.number} · ${e.title}", poster, s.id, e.season, e.number, from)))
            )
        )
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(tmdb?.backdrop ?: info?.backdrop)
        Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp)) {
            Row {
                Box(Modifier.width(120.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))) {
                    Poster(tmdb?.poster ?: poster, s.title, Modifier.fillMaxSize(), 240, 360)
                }
                Spacer(Modifier.width(24.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    T(s.title, 28, weight = FontWeight.SemiBold, maxLines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        s.year?.let { T(it.toString(), 14, C.Muted) }
                        info?.seasons?.size?.let { T("$it temporada${if (it > 1) "s" else ""}", 14, C.Muted) }
                        (tmdb?.rating ?: s.ratingText)?.let { T("★ $it", 14, C.Amber, FontWeight.SemiBold) }
                        s.lang?.let { LangBadge(it) }
                    }
                    val plot = tmdb?.overview?.takeIf { it.isNotBlank() } ?: info?.plot ?: s.plot
                    if (plot != null) T(plot, 14, C.Text.copy(alpha = 0.85f), maxLines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val all = info?.seasons?.values?.flatten().orEmpty()
                        val target: Pair<Episode, Long>? = when {
                            last == null -> all.firstOrNull()?.let { it to 0L }
                            !last.finished -> all.firstOrNull { it.id == last.streamId }?.let { it to last.position }
                            else -> all.indexOfFirst { it.id == last.streamId }.let { i -> all.getOrNull(i + 1) }?.let { it to 0L }
                        }
                        if (target != null) {
                            val (ep, pos) = target
                            val label = if (last == null) "Assistir T${ep.season}E${ep.number}" else if (pos > 0) "Continuar T${ep.season}E${ep.number}" else "Próximo: T${ep.season}E${ep.number}"
                            Pill(label, onClick = { playEp(ep, pos) }, primary = true, focusRequester = first, focusKey = "sd:play", icon = { PlayIcon(it) })
                            if (pos > 0) Pill("Episódio do início", onClick = { playEp(ep, 0) }, focusKey = "sd:start")
                        }
                        Pill(if (isFav) "★ Favorita" else "☆ Favoritar", onClick = {
                            Store.toggleFav(Fav(s.key, "series", s.id, s.title, poster))
                        }, selected = isFav)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (loading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spinner(22.dp); T("Carregando episódios…", 14, C.Muted)
                }
            } else if (info == null || info!!.seasons.isEmpty()) {
                T("Não encontrei os episódios dessa série no servidor.", 14, C.Muted)
            } else {
                val seasons = info!!.seasons
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(seasons.keys.toList()) { n ->
                        Pill("Temporada $n", onClick = { season = n }, selected = n == season, onFocused = { season = n })
                    }
                }
                Spacer(Modifier.height(10.dp))
                val eps = seasons[season].orEmpty()
                val listState = rememberLazyListState()
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(eps, key = { it.id }) { e ->
                        val p = store.progress.firstOrNull { it.key == "e:${e.id}" }
                        TvBox(onClick = { playEp(e, if (p != null && !p.finished) p.position else 0) }, Modifier.fillMaxWidth(), focusKey = "ep:${e.id}") { f ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(if (f) C.Amber else C.Surface.copy(alpha = 0.9f)).padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                T("E${e.number}", 14, if (f) C.Bg else C.Amber, FontWeight.Bold, modifier = Modifier.width(44.dp))
                                Column(Modifier.weight(1f)) {
                                    T(e.title, 15, if (f) C.Bg else C.Text, if (f) FontWeight.SemiBold else FontWeight.Normal)
                                    if (p != null && !p.finished && p.duration > 0) {
                                        Spacer(Modifier.height(4.dp))
                                        Box(Modifier.width(220.dp).height(3.dp).background(if (f) C.Bg.copy(alpha = 0.3f) else C.Border)) {
                                            Box(Modifier.fillMaxWidth(p.fraction).height(3.dp).background(if (f) C.Bg else C.Amber))
                                        }
                                    }
                                }
                                if (p?.finished == true) T("✓ visto", 12, if (f) C.Bg else C.Dim)
                                e.durationSecs?.takeIf { it > 0 }?.let { T("${it / 60} min", 12, if (f) C.Bg else C.Dim) }
                            }
                        }
                    }
                }
            }
        }
    }
}
