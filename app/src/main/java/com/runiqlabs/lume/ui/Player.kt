package com.runiqlabs.lume.ui

import android.content.Context
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C as MC
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import com.runiqlabs.lume.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
private fun buildPlayer(ctx: Context): ExoPlayer {
    val http = OkHttpDataSource.Factory(Http.client).setUserAgent(Http.UA)
    val extractors = androidx.media3.extractor.DefaultExtractorsFactory()
        .setConstantBitrateSeekingEnabled(true)
        .setConstantBitrateSeekingAlwaysEnabled(true)
    val sources = DefaultMediaSourceFactory(http, extractors)
    // Buffer pensado para o Mi Box: começa rápido e segura bem a internet oscilando
    val load = DefaultLoadControl.Builder()
        .setBufferDurationsMs(20_000, 60_000, 1_200, 2_500)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
    val renderers = DefaultRenderersFactory(ctx)
        .setEnableDecoderFallback(true)
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
    return ExoPlayer.Builder(ctx, renderers)
        .setMediaSourceFactory(sources)
        .setLoadControl(load)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .build().apply {
            setSeekParameters(SeekParameters.CLOSEST_SYNC) // pula para o quadro-chave mais próximo: avanço instantâneo
            // Áudio: o último idioma escolhido (padrão português).
            // Legenda: só a escolhida; sem escolha, liga sozinha a "forçada" (cenas em outra língua).
            val sub = Prefs.subLang
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(Prefs.audioLang.ifBlank { "pt" })
                .setPreferredTextLanguage(if (sub.isBlank() || sub == "off") null else sub)
                .setSelectUndeterminedTextLanguage(false)
                .build()
        }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(req: PlayRequest, onExit: () -> Unit, onOpen: (Route) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { buildPlayer(ctx) }
    var items by remember { mutableStateOf(req.items) }
    var index by remember { mutableIntStateOf(req.index) }
    val item = items[index]
    val live = item.kind == "live"

    var overlay by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<String?>(null) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    var retries by remember { mutableIntStateOf(0) }
    var useTs by remember { mutableStateOf(Prefs.liveTs) }
    var nextUp by remember { mutableStateOf<PlayItem?>(null) }
    var countdown by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    var panel by remember { mutableStateOf(false) }
    var showSkip by remember { mutableStateOf(false) }
    var skipped by remember { mutableStateOf(false) }
    var bufferingSince by remember { mutableLongStateOf(0L) }
    var bufferHint by remember { mutableStateOf<String?>(null) }
    var resumeAt by remember { mutableLongStateOf(0L) }
    var stuck by remember { mutableStateOf(false) }
    var stuckMsg by remember { mutableStateOf<String?>(null) }   // não conseguiu retomar do ponto: oferece opções   // último ponto bom (ou destino do avanço)
    var tracksTick by remember { mutableIntStateOf(0) }
    var subSize by remember { mutableIntStateOf(Prefs.subSize) }
    var subBg by remember { mutableStateOf(Prefs.subBg) }
    var recs by remember { mutableStateOf<List<Rec>>(emptyList()) }
    var recsOpen by remember { mutableStateOf(false) }
    var recsAsked by remember { mutableStateOf(false) }
    val lib by Library.state.collectAsState()

    fun touch() { overlay = true; lastTouch = System.currentTimeMillis() }

    fun urlFor(it: PlayItem): String? {
        val x = Session.x ?: return null
        return when (it.kind) {
            "movie" -> x.movieUrl(it.streamId, it.ext)
            "episode" -> x.episodeUrl(it.streamId, it.ext)
            else -> x.liveUrl(it.streamId, useTs)
        }
    }

    fun saveProgress() {
        val it = items[index]
        if (it.kind == "live") return
        val dur = player.duration.takeIf { d -> d > 0 && d != MC.TIME_UNSET } ?: return
        val pos = player.currentPosition.coerceIn(0, dur)
        val key = if (it.kind == "movie") "m:${it.streamId}" else "e:${it.streamId}"
        val group = if (it.kind == "movie") key else "s:${it.seriesId}"
        Store.putProgress(
            Progress(key, group, it.kind, it.streamId, it.ext, it.title, it.subtitle, it.poster, pos, dur, System.currentTimeMillis(), it.seriesId, it.season, it.episode)
        )
    }

    fun load(at: Long) {
        val url = urlFor(items[index]) ?: return
        status = null
        buffering = true
        player.setMediaItem(MediaItem.fromUri(url), if (live) MC.TIME_UNSET else at)
        player.prepare()
        player.playWhenReady = true
    }

    LaunchedEffect(index, useTs) {
        retries = 0
        nextUp = null
        recsOpen = false; recsAsked = false; recs = emptyList()
        skipped = false; showSkip = false
        resumeAt = items[index].startAt
        load(items[index].startAt)
        touch()
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    retries = 0; status = null
                    if (stuck) stuck = false
                }
                if (state == Player.STATE_ENDED) {
                    saveProgress()
                    val cur = items[index]
                    if (cur.kind == "episode" && cur.seriesId != null) {
                        scope.launch {
                            val x = Session.x ?: return@launch
                            val n = Library.nextEpisode(x, cur.seriesId, cur.season, cur.episode)
                            if (n != null) {
                                nextUp = cur.copy(
                                    streamId = n.id, ext = n.ext, subtitle = "T${n.season} · E${n.number} · ${n.title}",
                                    season = n.season, episode = n.number, startAt = 0,
                                )
                                countdown = 8
                            } else onExit()
                        }
                    } else if (cur.kind == "movie") {
                        if (recs.isNotEmpty()) recsOpen = true else onExit()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { tracksTick++ }

            override fun onPlayerError(error: PlaybackException) {
                retries++
                val cur = items[index]
                // Lê a resposta do servidor e explica o motivo, sem reconectar à toa
                val reason = explainError(error)
                if (reason != null) {
                    status = null; buffering = false
                    stuckMsg = reason; stuck = true
                    return
                }
                if (cur.kind == "live") {
                    // Canal caiu: tenta de novo sozinho e, se o HLS insistir em falhar, troca para TS
                    if (retries == 3 && !useTs) { useTs = true; return }
                    if (retries > 8) { status = "O canal não está respondendo. Tente outro ou volte mais tarde."; return }
                    status = "Reconectando o canal…"
                    scope.launch { delay(minOf(1000L * retries, 6000L)); load(0) }
                } else {
                    // depois de 2 tentativas, não fica preso reconectando: pergunta o que fazer
                    if (retries >= 3) { stuck = true; status = null; buffering = false; return }
                    status = "Reconectando…"
                    // volta exatamente onde você estava (ou para onde quis avançar), nunca para o começo
                    val at = maxOf(player.currentPosition, resumeAt)
                    scope.launch { delay(1200L * retries); load(at) }
                }
            }
        }
        player.addListener(listener)
        onDispose {
            saveProgress()
            player.removeListener(listener)
            player.release()
        }
    }

    // Relógio do player: atualiza tempo, esconde controles, salva de tempos em tempos
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            position = player.currentPosition
            if (player.isPlaying && position > 0 && pendingSeek == null) resumeAt = position
            duration = player.duration.takeIf { it > 0 && it != MC.TIME_UNSET } ?: 0L
            if (overlay && pendingSeek == null && playing && System.currentTimeMillis() - lastTouch > 4000) overlay = false
            // Créditos finais de um filme: prepara e mostra "Você pode gostar"
            val cur = items[index]
            if (cur.kind == "movie" && duration > 20 * 60_000L && !recsAsked && position > duration - maxOf(120_000L, duration / 25)) {
                recsAsked = true
                val m = Library.movie(cur.streamId)
                if (m != null) scope.launch {
                    recs = Recs.forMovie(lib, m)
                    if (recs.isNotEmpty()) recsOpen = true
                }
            }
            if (++tick % 20 == 0) saveProgress()
            // Pular abertura: aparece no ponto em que você pulou nos outros episódios
            val ep = items[index]
            val intro = ep.seriesId?.let { Store.intro(it) }
            showSkip = ep.kind == "episode" && intro != null && !skipped &&
                position in (intro.start - 3000)..(intro.end - 8000)
            // Travou? Mostra se o problema é a lista
            if (buffering && status == null) {
                if (bufferingSince == 0L) bufferingSince = System.currentTimeMillis()
                else if (System.currentTimeMillis() - bufferingSince > 6000) {
                    val mbps = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(ctx).bitrateEstimate / 1_000_000.0
                    bufferHint = if (mbps > 0.1) "A lista está entregando só ${String.format(java.util.Locale.US, "%.1f", mbps)} Mbps agora. A travada vem da lista, não do app."
                    else "Esperando o servidor da lista responder…"
                }
            } else { bufferingSince = 0L; bufferHint = null }
            delay(500)
        }
    }

    // Avanço suave: junta vários toques e só pula quando você solta
    /** Se você pula a abertura no começo do episódio, o Lume aprende onde ela fica. */
    fun learnIntro(from: Long, to: Long) {
        val it = items[index]
        val sid = it.seriesId ?: return
        if (it.kind != "episode" || skipped) return
        val jump = to - from
        if (from < 8 * 60_000L && jump in 20_000L..240_000L) {
            Store.setIntro(sid, from, to)
            skipped = true
        }
    }

    fun skipIntro() {
        val sid = items[index].seriesId ?: return
        val intro = Store.intro(sid) ?: return
        player.seekTo(intro.end)
        skipped = true; showSkip = false
    }

    LaunchedEffect(pendingSeek) {
        val target = pendingSeek ?: return@LaunchedEffect
        delay(650)
        learnIntro(player.currentPosition, target)
        resumeAt = target
        if (!player.isCurrentMediaItemSeekable) {
            // servidor não deixa pular direto: reabre o vídeo já no ponto escolhido
            load(target)
        } else player.seekTo(target)
        position = target
        pendingSeek = null
    }

    // Contagem do próximo episódio
    LaunchedEffect(nextUp, countdown) {
        val n = nextUp ?: return@LaunchedEffect
        if (countdown <= 0) {
            items = items + n
            index = items.lastIndex
            return@LaunchedEffect
        }
        delay(1000)
        countdown--
    }

    LaunchedEffect(stuck) { if (!stuck) { delay(50); runCatching { focus.requestFocus() } } }
    BackHandler {
        if (stuck) onExit()
        else if (panel) { panel = false; runCatching { focus.requestFocus() } }
        else if (recsOpen) { recsOpen = false; runCatching { focus.requestFocus() } }
        else if (nextUp != null) { nextUp = null; onExit() }
        else if (pendingSeek != null) pendingSeek = null
        else onExit()
    }

    fun seekBy(deltaMs: Long) {
        if (live || duration <= 0) return
        val base = pendingSeek ?: player.currentPosition
        pendingSeek = (base + deltaMs).coerceIn(0, (duration - 2000).coerceAtLeast(0))
        touch()
    }

    fun zap(step: Int) {
        if (!live || items.size < 2) return
        index = (index + step + items.size) % items.size
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                if (panel || recsOpen || stuck) return@onPreviewKeyEvent false
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val repeat = e.nativeKeyEvent.repeatCount
                val step = when {
                    repeat < 6 -> 10_000L
                    repeat < 20 -> 30_000L
                    else -> 60_000L
                }
                when (e.key) {
                    Key.DirectionRight, Key.MediaFastForward -> { if (live) touch() else seekBy(step); true }
                    Key.DirectionLeft, Key.MediaRewind -> { if (live) touch() else seekBy(-step); true }
                    Key.DirectionUp, Key.ChannelUp -> { if (live) zap(-1) else touch(); true }
                    Key.DirectionDown, Key.ChannelDown -> { if (live) zap(1) else { panel = true; overlay = false }; true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> {
                        if (showSkip) skipIntro()
                        else if (nextUp != null) countdown = 0
                        else if (pendingSeek != null) {
                            val t = pendingSeek!!
                            resumeAt = t
                            if (player.isCurrentMediaItemSeekable) player.seekTo(t) else load(t)
                            pendingSeek = null
                        }
                        else if (player.isPlaying) player.pause() else player.play()
                        touch(); true
                    }
                    Key.MediaPlay -> { player.play(); touch(); true }
                    Key.MediaPause -> { player.pause(); touch(); true }
                    else -> false
                }
            }
            .focusable()
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    keepScreenOn = true
                    isFocusable = false
                    this.player = player
                }
            },
            update = { v -> applySubtitleStyle(v, subSize, subBg) },
            modifier = Modifier.fillMaxSize(),
        )

        if (buffering && status == null && pendingSeek == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Spinner(44.dp)
                bufferHint?.let {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.clip(RoundedCornerShape(10.dp)).background(C.Scrim).padding(horizontal = 14.dp, vertical = 8.dp)) {
                        T(it, 13, C.Text, maxLines = 2)
                    }
                }
            }
        }

        if (stuck) {
            val fr = remember { FocusRequester() }
            LaunchedEffect(Unit) { delay(80); runCatching { fr.requestFocus() } }
            Column(
                Modifier.align(Alignment.Center).width(440.dp).clip(RoundedCornerShape(16.dp)).background(C.Surface).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                T(if (stuckMsg != null) "O servidor da lista recusou" else "Não consegui continuar deste ponto", 18, weight = FontWeight.SemiBold)
                T(
                    stuckMsg ?: if (resumeAt > 0) "O servidor da lista não está entregando o vídeo a partir de ${fmtTime(resumeAt)}. Isso costuma ser do servidor, não do app."
                    else "O servidor da lista não está entregando este vídeo agora.",
                    13, C.Muted, maxLines = 4,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Tentar de novo", onClick = { stuck = false; stuckMsg = null; retries = 0; load(if (live) 0 else resumeAt) }, primary = true, focusRequester = fr)
                    if (resumeAt > 0 && !live) Pill("Assistir do início", onClick = { stuck = false; stuckMsg = null; retries = 0; resumeAt = 0; load(0) })
                    Pill("Voltar", onClick = onExit)
                }
            }
        }

        if (showSkip && !panel) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 32.dp, bottom = if (overlay) 110.dp else 40.dp)
                    .clip(RoundedCornerShape(50)).background(C.Text).padding(horizontal = 18.dp, vertical = 10.dp)
            ) { T("Pular abertura  ·  OK", 15, C.Bg, FontWeight.SemiBold) }
        }

        status?.let {
            Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(C.Scrim).padding(horizontal = 20.dp, vertical = 12.dp)) {
                T(it, 15, C.Text, maxLines = 2)
            }
        }

        if (overlay || pendingSeek != null) {
            Overlay(item, live, position, duration, pendingSeek, playing, if (live) "${index + 1}/${items.size}" else null)
        }

        if (panel) {
            TrackPanel(
                player, tracksTick, subSize, subBg,
                onSize = { subSize = it; Prefs.subSize = it },
                onBg = { subBg = it; Prefs.subBg = it },
            )
        }

        if (recsOpen && recs.isNotEmpty()) {
            RecsPanel(recs, open = { r -> saveProgress(); onOpen(r) })
        }

        nextUp?.let { n ->
            Column(
                Modifier.align(Alignment.BottomEnd).padding(32.dp).width(320.dp).clip(RoundedCornerShape(14.dp))
                    .background(C.Surface).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                T("PRÓXIMO EPISÓDIO EM $countdown s", 11, C.Amber, FontWeight.Bold)
                T(n.subtitle, 15, maxLines = 2)
                T("OK para assistir agora · Voltar para sair", 12, C.Muted)
            }
        }
    }
}

@Composable
private fun BoxScope.Overlay(item: PlayItem, live: Boolean, position: Long, duration: Long, pending: Long?, playing: Boolean, zapInfo: String?) {
    var clock by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) { clock = Clock.hhmm(); delay(10_000) }
    }
    // topo
    Row(
        Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x990B0F17)).padding(horizontal = 32.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumeLogo(22.dp)
        Column(Modifier.weight(1f)) {
            T(item.title, 18, weight = FontWeight.SemiBold)
            if (item.subtitle.isNotBlank()) T(item.subtitle, 13, C.Muted)
        }
        T(clock, 16, C.Muted)
    }
    // base
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xB30B0F17)).padding(horizontal = 32.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (live) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xFFE5484D)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    T("AO VIVO", 11, Color.White, FontWeight.Bold)
                }
                if (item.num > 0) T("Canal ${item.num}", 13, C.Muted)
                zapInfo?.let { T(it, 12, C.Dim) }
                Spacer(Modifier.weight(1f))
                T("▲ ▼ troca de canal", 12, C.Dim)
            }
        } else {
            val shown = pending ?: position
            val frac = if (duration > 0) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f
            val playedFrac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.Border)) {
                Box(Modifier.fillMaxWidth(playedFrac).height(6.dp).background(C.Amber.copy(alpha = if (pending != null) 0.4f else 1f)))
                if (pending != null) Box(Modifier.fillMaxWidth(frac).height(6.dp).background(C.Amber))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(if (playing || pending != null) "" else "⏸ Pausado  ", 13, C.AmberLight, FontWeight.SemiBold)
                T(fmtTime(shown), 14, if (pending != null) C.Amber else C.Text, FontWeight.SemiBold)
                if (pending != null) {
                    val diff = pending - position
                    T("  (${if (diff >= 0) "+" else "−"}${fmtTime(kotlin.math.abs(diff))})", 13, C.AmberLight)
                }
                Spacer(Modifier.weight(1f))
                T("◀ ▶ 10s · segure para acelerar · ▼ áudio e legendas", 12, C.Dim)
                Spacer(Modifier.width(16.dp))
                T(fmtTime(duration), 14, C.Muted)
            }
        }
    }
}

// ---------------- Estilo da legenda ----------------
@androidx.annotation.OptIn(UnstableApi::class)
private fun applySubtitleStyle(v: PlayerView, size: Int, bg: Boolean) {
    val sv = v.subtitleView ?: return
    val scale = when (size) { 0 -> 0.85f; 2 -> 1.3f; else -> 1.05f }
    sv.setApplyEmbeddedStyles(false)
    sv.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale)
    sv.setStyle(
        CaptionStyleCompat(
            android.graphics.Color.WHITE,
            if (bg) 0xB3000000.toInt() else android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
            if (bg) CaptionStyleCompat.EDGE_TYPE_NONE else CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            android.graphics.Color.BLACK,
            null,
        )
    )
}

// ---------------- Painel de áudio e legendas (▼) ----------------
private data class TrackOpt(val label: String, val selected: Boolean, val pick: () -> Unit)

private val PT_BR = Locale("pt", "BR")

private fun trackName(f: Format, audio: Boolean): String {
    val lang = f.language?.takeIf { it.isNotBlank() && it != "und" }
    val langName = lang?.let { Locale.forLanguageTag(it).getDisplayLanguage(PT_BR) }
        ?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.titlecase(PT_BR) }
    val label = f.label?.takeIf { it.isNotBlank() }
    var name = when {
        label != null && langName != null && !label.contains(langName, true) -> "$langName · $label"
        label != null -> label
        langName != null -> langName
        else -> if (audio) "Faixa de áudio" else "Legenda"
    }
    if (audio && f.channelCount >= 6) name += " (5.1)"
    if (!audio && (f.selectionFlags and MC.SELECTION_FLAG_FORCED) != 0) name += " — só cenas em outra língua"
    return name
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun BoxScope.TrackPanel(
    player: ExoPlayer,
    tick: Int,
    subSize: Int,
    subBg: Boolean,
    onSize: (Int) -> Unit,
    onBg: (Boolean) -> Unit,
) {
    var refresh by remember { mutableIntStateOf(0) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }

    val (audio, text) = remember(tick, refresh) {
        val a = ArrayList<TrackOpt>()
        val t = ArrayList<TrackOpt>()
        val params = player.trackSelectionParameters
        val textOff = params.disabledTrackTypes.contains(MC.TRACK_TYPE_TEXT)
        for (g in player.currentTracks.groups) {
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                when (g.type) {
                    MC.TRACK_TYPE_AUDIO -> a += TrackOpt(trackName(f, true), g.isTrackSelected(i)) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                            .build()
                        Prefs.audioLang = f.language ?: ""
                        refresh++
                    }
                    MC.TRACK_TYPE_TEXT -> t += TrackOpt(trackName(f, false), !textOff && g.isTrackSelected(i)) {
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                            .build()
                        val forced = (f.selectionFlags and MC.SELECTION_FLAG_FORCED) != 0
                        Prefs.subLang = if (forced) "" else (f.language ?: "")
                        refresh++
                    }
                }
            }
        }
        val anyText = t.any { it.selected }
        val off = TrackOpt("Desligada", textOff || !anyText) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(MC.TRACK_TYPE_TEXT, true)
                .build()
            Prefs.subLang = "off"
            refresh++
        }
        a to (listOf(off) + t)
    }

    Row(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xEB0B0F17))
            .padding(horizontal = 32.dp, vertical = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            T("ÁUDIO", 12, C.Amber, FontWeight.Bold)
            if (audio.isEmpty()) T("Só uma faixa de áudio", 13, C.Dim)
            LazyColumn(Modifier.heightIn(max = 190.dp)) {
                itemsIndexed(audio) { i, o -> TrackRow(o, if (i == 0) first else null) }
            }
        }
        Column(Modifier.weight(1.3f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            T("LEGENDAS", 12, C.Amber, FontWeight.Bold)
            LazyColumn(Modifier.heightIn(max = 190.dp)) {
                itemsIndexed(text) { i, o -> TrackRow(o, if (i == 0 && audio.isEmpty()) first else null) }
            }
            if (text.size == 1) T("Este vídeo não trouxe legendas", 12, C.Dim)
        }
        Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            T("TAMANHO DA LEGENDA", 12, C.Amber, FontWeight.Bold)
            listOf("Pequena", "Média", "Grande").forEachIndexed { i, l -> TrackRow(TrackOpt(l, subSize == i) { onSize(i) }, null) }
            Spacer(Modifier.height(6.dp))
            T("FUNDO", 12, C.Amber, FontWeight.Bold)
            TrackRow(TrackOpt("Com fundo escuro", subBg) { onBg(true) }, null)
            TrackRow(TrackOpt("Sem fundo", !subBg) { onBg(false) }, null)
        }
    }
}

@Composable
private fun TrackRow(o: TrackOpt, fr: FocusRequester?) {
    TvBox(onClick = o.pick, Modifier.fillMaxWidth().padding(vertical = 1.dp), fr) { f ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(if (f) C.Amber else Color.Transparent).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            T(if (o.selected) "✓" else " ", 14, if (f) C.Bg else C.Amber, FontWeight.Bold, modifier = Modifier.width(14.dp))
            T(o.label, 14, if (f) C.Bg else if (o.selected) C.Text else C.Muted, if (o.selected || f) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}

// ---------------- Você pode gostar (fim do filme) ----------------
@Composable
private fun BoxScope.RecsPanel(recs: List<Rec>, open: (Route) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xEB0B0F17))
            .padding(horizontal = 32.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("VOCÊ PODE GOSTAR", 13, C.Amber, FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            T("Voltar para ver os créditos", 12, C.Dim)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(recs, key = { _, r -> r.key }) { i, r -> RecCard(r, "recs", 104.dp, if (i == 0) first else null, open) }
        }
    }
}


/** Código HTTP que o servidor da lista respondeu (se houver). */
private fun httpCode(e: Throwable?): Int? {
    var c = e
    var guard = 0
    while (c != null && guard++ < 8) {
        if (c is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) return c.responseCode
        c = c.cause
    }
    return null
}

/** Explica em português por que o vídeo não tocou. null = erro passageiro, vale tentar de novo. */
private fun explainError(e: PlaybackException): String? {
    val acc = AccountState.info.value
    if (acc?.expired == true) {
        return "Sua lista venceu${acc.dateText?.let { " em $it" } ?: ""}. Renove com o fornecedor ou troque a lista em Ajustes."
    }
    return when (val code = httpCode(e)) {
        401, 403 -> "O servidor recusou o vídeo (código $code). Normalmente é limite de telas: feche a lista em outro aparelho. Se continuar, a lista pode ter sido bloqueada."
        404, 410 -> "Este vídeo não existe mais no servidor da lista. Tente outra versão ou outro filme."
        429, 458, 509 -> "A lista está no limite de conexões agora (código $code). Feche em outro aparelho ou tente em alguns minutos."
        else -> null
    }
}
