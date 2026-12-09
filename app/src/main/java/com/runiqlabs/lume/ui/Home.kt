@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.runiqlabs.lume.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TABS = listOf("Início", "Filmes", "Séries", "Canais")

@Composable
fun HomeScreen(lib: Lib, nav: Nav) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabFr = remember { List(TABS.size) { FocusRequester() } }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var lastBack by remember { mutableLongStateOf(0L) }
    var exitHint by remember { mutableStateOf(false) }

    fun focusTab(i: Int) = scope.launch { delay(40); runCatching { tabFr[i].requestFocus() } }

    // Voltar: primeiro volta para o Início; no Início, aperte de novo para sair
    BackHandler {
        if (tab != 0) { tab = 0; focusTab(0) }
        else {
            val now = System.currentTimeMillis()
            if (now - lastBack < 2500) (ctx as? android.app.Activity)?.finish()
            else { lastBack = now; exitHint = true; focusTab(0) }
        }
    }
    LaunchedEffect(exitHint) { if (exitHint) { delay(2500); exitHint = false } }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 18.dp)) {
            TopBar(tab, onTab = { i -> if (i != tab) { tab = i; focusTab(i) } }, nav, tabFr)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> StartTab(lib, nav)
                    1 -> key("movies") { CatalogTab(lib, nav, series = false) }
                    2 -> key("series") { CatalogTab(lib, nav, series = true) }
                    else -> ChannelsTab(lib, nav)
                }
            }
        }
        if (exitHint) {
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp).clip(RoundedCornerShape(50))
                    .background(C.Surface2).padding(horizontal = 18.dp, vertical = 10.dp)
            ) { T("Aperte voltar de novo para sair", 14, C.Text) }
        }
    }
}

@Composable
private fun TopBar(tab: Int, onTab: (Int) -> Unit, nav: Nav, tabFr: List<FocusRequester>) {
    var clock by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) { clock = Clock.hhmm(); delay(10_000) }
    }
    val lib by Library.state.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LumeLogo(28.dp)
        T("Lume", 20, weight = FontWeight.SemiBold)
        Spacer(Modifier.width(18.dp))
        TABS.forEachIndexed { i, label ->
            Pill(label, onClick = { onTab(i) }, selected = tab == i, focusRequester = tabFr[i])
        }
        Spacer(Modifier.weight(1f))
        if (lib.refreshing) {
            Spinner(14.dp); T("atualizando lista", 11, C.Dim)
        }
        // Vencimento da lista, sempre à vista
        val acc by AccountState.info.collectAsState()
        acc?.let { a ->
            val days = a.daysLeft
            val (label, fg, bg) = when {
                a.expired -> Triple("Lista vencida${a.dateText?.let { " em $it" } ?: ""}", Color(0xFFFF8A80), Color(0x33E5484D))
                days == null -> Triple("Lista sem vencimento", C.Muted, C.Surface2)
                days == 0L -> Triple("Lista vence hoje", C.AmberLight, C.Amber.copy(alpha = 0.18f))
                days <= 7 -> Triple("Lista vence em $days dia${if (days > 1) "s" else ""}", C.AmberLight, C.Amber.copy(alpha = 0.18f))
                else -> Triple("Lista até ${a.dateText}", C.Muted, C.Surface2)
            }
            Box(Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 12.dp, vertical = 6.dp)) {
                T(label, 12, fg, FontWeight.SemiBold)
            }
        }
        Pill("Buscar", onClick = { nav.go(Route.Search) }, icon = { SearchIcon(it, 14.dp) }, focusKey = "top:search")
        Pill("", onClick = { nav.go(Route.Settings) }, icon = { GearIcon(it, 16.dp) }, focusKey = "top:settings")
        T(clock, 16, C.Muted, FontWeight.Medium)
    }
}

// ---------------- Início ----------------
@Composable
private fun StartTab(lib: Lib, nav: Nav) {
    val store by Store.data.collectAsState()
    val cont = remember(store) { Store.continueList(store) }
    val favs = store.favs
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // último filme que você viu até o fim
    val because = remember(store) {
        store.progress.filter { it.kind == "movie" && it.finished && it.duration > 1 }.maxByOrNull { it.updatedAt }
            ?.let { Library.movie(it.streamId) }
    }
    var becauseRecs by remember { mutableStateOf<List<Rec>>(emptyList()) }
    LaunchedEffect(because?.id) {
        becauseRecs = if (because != null) Recs.forMovie(lib, because).take(16) else emptyList()
    }

    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
        item(key = "hero") { HeroCarousel(lib, nav, onFocus = { scope.launch { listState.animateScrollToItem(0) } }) }
        if (cont.isNotEmpty()) item(key = "cont") { Column {
            ShelfTitle("Continue assistindo", "de onde você parou")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(cont, key = { it.group }) { p ->
                    val cardFr = remember { FocusRequester() }
                    PosterCard(
                        focusRequester = cardFr,
                        title = if (p.kind == "episode") (Library.series(p.seriesId ?: "")?.title ?: p.title) else p.title,
                        image = p.poster,
                        sub = if (p.kind == "episode") (if (p.finished) "Próximo episódio" else "T${p.season} · E${p.episode}") else fmtLeft(p.position, p.duration),
                        progress = if (p.finished) null else p.fraction,
                        focusKey = "cont:${p.group}",
                        onLongClick = { fr ->
                            val show = p.seriesId?.let { Library.series(it) }
                            val movie = if (p.kind == "movie") Library.movie(p.streamId) else null
                            val title = show?.title ?: p.title
                            ItemMenu.open(title, buildList {
                                add(MenuOption("Remover do Continue assistindo") { Store.hideFromContinue(p.group) })
                                if (show != null) {
                                    add(MenuOption("Ver episódios") { nav.go(Route.SeriesDetail(show)) })
                                    add(MenuOption(if (Store.isFav(show.key)) "Remover dos favoritos" else "Adicionar aos favoritos") { Store.toggleFav(Fav(show.key, "series", show.id, show.title, p.poster)) })
                                } else if (movie != null) {
                                    add(MenuOption("Ver detalhes") { nav.go(Route.MovieDetail(movie)) })
                                    add(MenuOption(if (Store.isFav(movie.key)) "Remover dos favoritos" else "Adicionar aos favoritos") { Store.toggleFav(Fav(movie.key, "movie", movie.id, movie.title, p.poster)) })
                                    add(MenuOption("Marcar como visto") { Store.markMovieWatched(movie.id, movie.ext, movie.title, p.poster) })
                                }
                            }, fr)
                        },
                        onClick = {
                            if (!p.finished && p.position > 30_000) {
                                // escolha: continuar de onde parou ou recomeçar
                                val show = p.seriesId?.let { Library.series(it) }
                                ItemMenu.open(show?.title ?: p.title, buildList {
                                    add(MenuOption("▶  Continuar de ${fmtTime(p.position)}") { scope.launch { resume(p, nav) } })
                                    add(MenuOption(if (p.kind == "episode") "↺  Começar o episódio do início" else "↺  Começar do início") { scope.launch { resume(p, nav, fromStart = true) } })
                                    if (show != null) add(MenuOption("Ver episódios") { nav.go(Route.SeriesDetail(show)) })
                                }, cardFr, waitRelease = false)
                            } else scope.launch { resume(p, nav) }
                        },
                    )
                }
            }
        } }
        if (lib.launches.isNotEmpty()) item(key = "launch") { Column {
            ShelfTitle("Lançamentos", "filmes de ${Catalog.currentYear}")
            MovieRow(lib.launches.take(40), nav, "home:launch")
        } }
        if (because != null && becauseRecs.isNotEmpty()) item(key = "because") { Column {
            ShelfTitle("Porque você assistiu ${because.title}", null)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(becauseRecs, key = { it.key }) { r -> RecCard(r, "because") { nav.go(it) } }
            }
        } }
        if (favs.isNotEmpty()) item(key = "favs") { Column {
            ShelfTitle("Meus favoritos", null)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(favs, key = { it.key }) { f ->
                    PosterCard(f.title, f.poster, focusKey = "fav:${f.key}", onClick = {
                        if (f.kind == "movie") Library.movie(f.id)?.let { nav.go(Route.MovieDetail(it)) }
                        else Library.series(f.id)?.let { nav.go(Route.SeriesDetail(it)) }
                    })
                }
            }
        } }
        if (lib.newSeries.isNotEmpty()) item(key = "series") { Column {
            ShelfTitle("Séries com episódios novos", null)
            SeriesRow(lib.newSeries.take(40), nav, "home:series")
        } }
        if (lib.movies.isNotEmpty()) item(key = "added") { Column {
            ShelfTitle("Adicionados recentemente", null)
            MovieRow(lib.movies.take(40), nav, "home:added")
        } }
    }
}

/** Continua de onde parou: filme ou episódio direto no player. */
suspend fun resume(p: Progress, nav: Nav, fromStart: Boolean = false) {
    val x = Session.x ?: return
    val at = if (fromStart) 0L else p.position
    if (p.kind == "movie") {
        nav.go(Route.Play(PlayRequest(listOf(PlayItem("movie", p.streamId, p.ext, p.title, poster = p.poster, startAt = at)))))
        return
    }
    val sid = p.seriesId ?: return
    if (!p.finished) {
        nav.go(Route.Play(PlayRequest(listOf(PlayItem("episode", p.streamId, p.ext, p.title, p.subtitle, p.poster, sid, p.season, p.episode, at)))))
        return
    }
    val next = Library.nextEpisode(x, sid, p.season, p.episode)
    val show = Library.series(sid)
    if (next != null) {
        val name = show?.title ?: p.title
        nav.go(Route.Play(PlayRequest(listOf(PlayItem("episode", next.id, next.ext, name, "T${next.season} · E${next.number} · ${next.title}", p.poster, sid, next.season, next.number)))))
    } else if (show != null) nav.go(Route.SeriesDetail(show))
}

@Composable
private fun ShelfTitle(title: String, sub: String?) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 4.dp)) {
        T(title, 18, weight = FontWeight.SemiBold)
        if (sub != null) T(sub, 12, C.Dim)
    }
}

fun movieMenu(m: Movie, poster: String?, open: (Route) -> Unit): List<MenuOption> {
    val fav = Store.isFav(m.key)
    val prog = Store.progress(m.key)
    return buildList {
        add(MenuOption("Ver detalhes") { open(Route.MovieDetail(m)) })
        add(MenuOption(if (fav) "Remover dos favoritos" else "Adicionar aos favoritos") { Store.toggleFav(Fav(m.key, "movie", m.id, m.title, poster)) })
        if (prog != null && !prog.finished) add(MenuOption("Remover do Continue assistindo") { Store.hideFromContinue(m.key) })
        if (prog?.finished != true) add(MenuOption("Marcar como visto") { Store.markMovieWatched(m.id, m.ext, m.title, poster) })
    }
}

fun seriesMenu(s: Series, poster: String?, open: (Route) -> Unit): List<MenuOption> {
    val fav = Store.isFav(s.key)
    val inContinue = Store.continueList().any { it.group == s.key }
    return buildList {
        add(MenuOption("Ver episódios") { open(Route.SeriesDetail(s)) })
        add(MenuOption(if (fav) "Remover dos favoritos" else "Adicionar aos favoritos") { Store.toggleFav(Fav(s.key, "series", s.id, s.title, poster)) })
        if (inContinue) add(MenuOption("Remover do Continue assistindo") { Store.hideFromContinue(s.key) })
    }
}

@Composable
fun MovieCard(m: Movie, nav: Nav, keyPrefix: String, width: androidx.compose.ui.unit.Dp? = 112.dp, onFocused: (() -> Unit)? = null) {
    MovieCardAt(m, keyPrefix, width, onFocused) { nav.go(it) }
}

@Composable
fun MovieCardAt(m: Movie, keyPrefix: String, width: androidx.compose.ui.unit.Dp?, onFocused: (() -> Unit)? = null, fr: FocusRequester? = null, open: (Route) -> Unit) {
    val img = rememberPoster("movie", m.tmdbId, m.title, m.year, m.icon, m.sortKey)
    PosterCard(
        m.title, img, m.lang, m.year?.toString(), width, focusKey = "$keyPrefix:${m.id}", onFocused = onFocused, focusRequester = fr,
        onLongClick = { fr -> ItemMenu.open(m.title, movieMenu(m, img, open), fr) },
        rating = m.ratingText ?: Tmdb.cachedRating("movie", m.tmdbId, m.title, m.year, m.sortKey).takeIf { img != null },
    ) { open(Route.MovieDetail(m)) }
}

@Composable
fun SeriesCard(s: Series, nav: Nav, keyPrefix: String, width: androidx.compose.ui.unit.Dp? = 112.dp) {
    SeriesCardAt(s, keyPrefix, width) { nav.go(it) }
}

@Composable
fun SeriesCardAt(s: Series, keyPrefix: String, width: androidx.compose.ui.unit.Dp?, fr: FocusRequester? = null, open: (Route) -> Unit) {
    val img = rememberPoster("tv", s.tmdbId, s.title, s.year, s.cover, s.sortKey)
    PosterCard(
        s.title, img, s.lang, s.year?.toString(), width, focusKey = "$keyPrefix:${s.id}", focusRequester = fr,
        onLongClick = { fr -> ItemMenu.open(s.title, seriesMenu(s, img, open), fr) },
        rating = s.ratingText ?: Tmdb.cachedRating("tv", s.tmdbId, s.title, s.year, s.sortKey).takeIf { img != null },
    ) { open(Route.SeriesDetail(s)) }
}

@Composable
fun RecCard(r: Rec, keyPrefix: String, width: androidx.compose.ui.unit.Dp? = 112.dp, fr: FocusRequester? = null, open: (Route) -> Unit) {
    when (r) {
        is Rec.M -> MovieCardAt(r.movie, keyPrefix, width, fr = fr, open = open)
        is Rec.S -> SeriesCardAt(r.series, keyPrefix, width, fr, open)
    }
}

@Composable
private fun MovieRow(list: List<Movie>, nav: Nav, keyPrefix: String) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(list, key = { it.id }) { MovieCard(it, nav, keyPrefix) }
    }
}

@Composable
private fun SeriesRow(list: List<Series>, nav: Nav, keyPrefix: String) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(list, key = { it.id }) { SeriesCard(it, nav, keyPrefix) }
    }
}

/** Destaque do topo: lançamentos passando sozinhos, com capa, nota e resumo. */
@Composable
private fun HeroCarousel(lib: Lib, nav: Nav, onFocus: () -> Unit) {
    val items = remember(lib) {
        lib.launches.sortedWith(compareByDescending<Movie> { it.year ?: 0 }.thenByDescending { it.added }).take(10)
    }
    if (items.isEmpty()) return
    var idx by rememberSaveable { mutableIntStateOf(0) }
    var heroFocused by remember { mutableStateOf(false) }
    var focusedBtn by remember { mutableIntStateOf(-1) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (FocusMemory.pending == null) { delay(150); runCatching { first.requestFocus() } }
    }
    // troca sozinho a cada 8 s (para enquanto você está com o controle em cima)
    LaunchedEffect(items, heroFocused) {
        while (true) {
            delay(8000)
            if (!heroFocused) idx = (idx + 1) % items.size
        }
    }
    val m = items[idx.coerceIn(0, items.lastIndex)]
    var tmdb by remember { mutableStateOf<TmdbInfo?>(null) }
    var vod by remember { mutableStateOf<VodInfo?>(null) }
    LaunchedEffect(m.id) {
        tmdb = null; vod = null
        tmdb = Tmdb.info("movie", m.tmdbId, m.title, m.year)
        if (tmdb?.overview.isNullOrBlank() || tmdb?.backdrop == null) Session.x?.let { vod = Library.vodInfo(it, m.id) }
    }
    val rating = tmdb?.rating ?: m.ratingText ?: vod?.rating
    val plot = tmdb?.overview?.takeIf { it.isNotBlank() } ?: vod?.plot
    val backdrop = tmdb?.backdrop ?: vod?.backdrop
    val poster = rememberPoster("movie", m.tmdbId, m.title, m.year, m.icon, m.sortKey)

    val shape = RoundedCornerShape(20.dp)
    Row(Modifier.fillMaxWidth().height(200.dp).clip(shape).background(C.Surface).border(1.dp, C.Border, shape)) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 26.dp, vertical = 18.dp), verticalArrangement = Arrangement.Center) {
            T("LANÇAMENTO", 11, C.Amber, FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            T(m.title, 26, weight = FontWeight.SemiBold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                m.year?.let { T(it.toString(), 13, C.Muted) }
                if (rating != null) T("★ $rating", 13, C.Amber, FontWeight.SemiBold)
                m.lang?.let { LangBadge(it) }
            }
            if (plot != null) {
                Spacer(Modifier.height(6.dp))
                T(plot, 13, C.Text.copy(alpha = 0.8f), maxLines = 3)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        // ▶ no "Detalhes" passa para o próximo lançamento; ◀ no "Assistir" volta
                        e.key == Key.DirectionRight && focusedBtn == 1 -> { idx = (idx + 1) % items.size; true }
                        e.key == Key.DirectionLeft && focusedBtn == 0 -> { idx = (idx - 1 + items.size) % items.size; true }
                        else -> false
                    }
                },
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Pill("Assistir", onClick = {
                    nav.go(Route.Play(PlayRequest(listOf(PlayItem("movie", m.id, m.ext, m.title, poster = poster)))))
                }, primary = true, focusRequester = first, icon = { PlayIcon(it) }, onFocused = { heroFocused = true; focusedBtn = 0; onFocus() }, focusKey = "hero:play")
                Pill("Detalhes", onClick = { nav.go(Route.MovieDetail(m)) }, onFocused = { heroFocused = true; focusedBtn = 1; onFocus() }, focusKey = "hero:info")
                T("‹ ›", 16, C.Dim, FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                items.forEachIndexed { i, _ ->
                    Box(Modifier.size(if (i == idx) 18.dp else 6.dp, 6.dp).clip(RoundedCornerShape(3.dp)).background(if (i == idx) C.Amber else C.Border))
                }
            }
        }
        Box(Modifier.width(400.dp).fillMaxHeight()) {
            val img = backdrop ?: poster
            if (img != null) Poster(img, "", Modifier.fillMaxSize(), 800, 400)
        }
    }
    // quando o foco sai do destaque, volta a girar
    LaunchedEffect(heroFocused) {
        if (heroFocused) { delay(15000); heroFocused = false }
    }
}

// ---------------- Filmes e Séries ----------------
private data class Section(val id: String, val label: String, val count: Int)

@Composable
private fun CatalogTab(lib: Lib, nav: Nav, series: Boolean) {
    val store by Store.data.collectAsState()
    val cy = Catalog.currentYear
    val sections = remember(lib, series, store.favs.size) {
        buildList {
            if (series) {
                add(Section("new", "Novidades", lib.series.size.coerceAtMost(300)))
                add(Section("y$cy", "Séries de $cy", lib.seriesByYear[cy]?.size ?: 0))
                add(Section("y${cy - 1}", "Séries de ${cy - 1}", lib.seriesByYear[cy - 1]?.size ?: 0))
                add(Section("fav", "Favoritas", store.favs.count { it.kind == "series" }))
                add(Section("all", "Todas", lib.series.size))
                lib.seriesCats.forEach { add(Section("c:${it.id}", it.label, it.count)) }
            } else {
                add(Section("launch", "Lançamentos", lib.launches.size))
                add(Section("y$cy", "Filmes de $cy", lib.moviesByYear[cy]?.size ?: 0))
                add(Section("y${cy - 1}", "Filmes de ${cy - 1}", lib.moviesByYear[cy - 1]?.size ?: 0))
                add(Section("fav", "Favoritos", store.favs.count { it.kind == "movie" }))
                add(Section("all", "Todos", lib.movies.size))
                lib.movieCats.forEach { add(Section("c:${it.id}", it.label, it.count)) }
            }
        }
    }
    var selected by rememberSaveable(series) { mutableStateOf(sections.first().id) }
    var pending by remember { mutableStateOf<String?>(null) }
    var az by rememberSaveable(series) { mutableStateOf(false) }
    LaunchedEffect(pending) {
        val p = pending ?: return@LaunchedEffect
        delay(300)
        selected = p
    }

    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(210.dp).fillMaxHeight().focusRestorer(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(sections, key = { it.id }) { s ->
                SideItem(s.label, s.count, s.id == selected, onFocused = { pending = s.id }, onClick = { selected = s.id })
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            val sec = sections.firstOrNull { it.id == selected } ?: sections.first()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                T(sec.label, 20, weight = FontWeight.SemiBold)
                T("${sec.count}", 13, C.Dim)
                Spacer(Modifier.weight(1f))
                Pill("Lançamento", onClick = { az = false }, selected = !az)
                Pill("Por nome", onClick = { az = true }, selected = az)
            }
            Spacer(Modifier.height(8.dp))
            key(selected, az) {
                val gridState = rememberLazyGridState()
                if (series) {
                    val list = remember(lib, selected, az, store.favs) {
                        val base = when {
                            selected == "new" -> lib.newSeries.take(300)
                            selected == "all" -> lib.series
                            selected == "fav" -> store.favs.filter { it.kind == "series" }.mapNotNull { f -> lib.series.firstOrNull { it.id == f.id } }
                            selected.startsWith("y") -> lib.seriesByYear[selected.drop(1).toIntOrNull()].orEmpty()
                            else -> lib.seriesByCat[selected.removePrefix("c:")].orEmpty()
                        }
                        when {
                            az -> base.sortedBy { it.sortKey }
                            selected == "new" -> base
                            else -> base.sortedWith(compareByDescending<Series> { it.year ?: 0 }.thenByDescending { it.updated })
                        }
                    }
                    if (list.isEmpty()) EmptyNote(if (selected == "fav") "Aperte ★ Favoritar numa série para ela aparecer aqui." else "Nada por aqui.")
                    LazyVerticalGrid(GridCells.Fixed(6), state = gridState, modifier = Modifier.focusRestorer(), contentPadding = PaddingValues(bottom = 32.dp)) {
                        items(list, key = { it.id }) { SeriesCard(it, nav, "grid:s:$selected", null) }
                    }
                } else {
                    val list = remember(lib, selected, az, store.favs) {
                        val base = when {
                            selected == "launch" -> lib.launches
                            selected == "all" -> lib.movies
                            selected == "fav" -> store.favs.filter { it.kind == "movie" }.mapNotNull { f -> lib.movies.firstOrNull { it.id == f.id } }
                            selected.startsWith("y") -> lib.moviesByYear[selected.drop(1).toIntOrNull()].orEmpty()
                            else -> lib.moviesByCat[selected.removePrefix("c:")].orEmpty()
                        }
                        if (az) base.sortedBy { it.sortKey }
                        else base.sortedWith(compareByDescending<Movie> { it.year ?: 0 }.thenByDescending { it.added })
                    }
                    if (list.isEmpty()) EmptyNote(if (selected == "fav") "Aperte ★ Favoritar num filme para ele aparecer aqui." else "Nada por aqui.")
                    LazyVerticalGrid(GridCells.Fixed(6), state = gridState, modifier = Modifier.focusRestorer(), contentPadding = PaddingValues(bottom = 32.dp)) {
                        items(list, key = { it.id }) { MovieCard(it, nav, "grid:m:$selected", null) }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyNote(text: String) {
    T(text, 14, C.Dim, maxLines = 2, modifier = Modifier.padding(top = 24.dp))
}

// ---------------- Canais ----------------
@Composable
private fun ChannelsTab(lib: Lib, nav: Nav) {
    val sections = remember(lib) {
        listOf(Section("all", "Todos", lib.channels.size)) + lib.liveCats.map { Section("c:${it.id}", it.label, it.count) }
    }
    var selected by rememberSaveable { mutableStateOf("all") }
    var pending by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pending) {
        val p = pending ?: return@LaunchedEffect
        delay(300); selected = p
    }
    val list = remember(lib, selected) {
        if (selected == "all") lib.channels else lib.channelsByCat[selected.removePrefix("c:")].orEmpty()
    }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(210.dp).fillMaxHeight().focusRestorer(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(sections, key = { it.id }) { s ->
                SideItem(s.label, s.count, s.id == selected, onFocused = { pending = s.id }, onClick = { selected = s.id })
            }
        }
        Spacer(Modifier.width(16.dp))
        key(selected) {
            LazyColumn(Modifier.weight(1f).focusRestorer(), contentPadding = PaddingValues(bottom = 32.dp)) {
                items(list.size, key = { list[it].id }) { i ->
                    val ch = list[i]
                    TvBox(onClick = {
                        val items = list.map { PlayItem("live", it.id, "", it.name, poster = it.logo, num = it.num) }
                        nav.go(Route.Play(PlayRequest(items, i)))
                    }, Modifier.fillMaxWidth().padding(vertical = 2.dp), focusKey = "ch:$selected:${ch.id}") { f ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (f) C.Amber else C.Surface).padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            T(if (ch.num > 0) ch.num.toString() else "", 13, if (f) C.Bg else C.Dim, modifier = Modifier.width(40.dp))
                            Box(Modifier.size(width = 56.dp, height = 32.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF0E1320))) {
                                if (ch.logo != null) Poster(ch.logo, "", Modifier.fillMaxSize().padding(2.dp), 112, 64, crop = false)
                            }
                            T(ch.name, 15, if (f) C.Bg else C.Text, if (f) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
