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
import com.runiqlabs.lume.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
private fun buildPlayer(ctx: Context): ExoPlayer {
    val http = OkHttpDataSource.Factory(Http.client).setUserAgent(Http.UA)
    val sources = DefaultMediaSourceFactory(ctx).setDataSourceFactory(http)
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
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage("pt")
                .setPreferredTextLanguage("pt")
                .build()
        }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(req: PlayRequest, onExit: () -> Unit) {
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
        load(items[index].startAt)
        touch()
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) { retries = 0; status = null }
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
                    } else if (cur.kind == "movie") onExit()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }

            override fun onPlayerError(error: PlaybackException) {
                retries++
                val cur = items[index]
                if (cur.kind == "live") {
                    // Canal caiu: tenta de novo sozinho e, se o HLS insistir em falhar, troca para TS
                    if (retries == 3 && !useTs) { useTs = true; return }
                    if (retries > 8) { status = "O canal não está respondendo. Tente outro ou volte mais tarde."; return }
                    status = "Reconectando o canal…"
                    scope.launch { delay(minOf(1000L * retries, 6000L)); load(0) }
                } else {
                    if (retries > 5) { status = "Não consegui carregar. Verifique a internet e tente de novo."; return }
                    status = "Reconectando…"
                    val at = player.currentPosition
                    scope.launch { delay(1500L * retries); load(at) }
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
            duration = player.duration.takeIf { it > 0 && it != MC.TIME_UNSET } ?: 0L
            if (overlay && pendingSeek == null && playing && System.currentTimeMillis() - lastTouch > 4000) overlay = false
            if (++tick % 20 == 0) saveProgress()
            delay(500)
        }
    }

    // Avanço suave: junta vários toques e só pula quando você solta
    LaunchedEffect(pendingSeek) {
        val target = pendingSeek ?: return@LaunchedEffect
        delay(650)
        player.seekTo(target)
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

    LaunchedEffect(Unit) { delay(50); runCatching { focus.requestFocus() } }
    BackHandler {
        if (nextUp != null) { nextUp = null; onExit() }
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
                    Key.DirectionDown, Key.ChannelDown -> { if (live) zap(1) else touch(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar -> {
                        if (nextUp != null) countdown = 0
                        else if (pendingSeek != null) { player.seekTo(pendingSeek!!); pendingSeek = null }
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
            modifier = Modifier.fillMaxSize(),
        )

        if (buffering && status == null && pendingSeek == null) {
            Box(Modifier.align(Alignment.Center)) { Spinner(44.dp) }
        }

        status?.let {
            Box(Modifier.align(Alignment.Center).clip(RoundedCornerShape(12.dp)).background(C.Scrim).padding(horizontal = 20.dp, vertical = 12.dp)) {
                T(it, 15, C.Text, maxLines = 2)
            }
        }

        if (overlay || pendingSeek != null) {
            Overlay(item, live, position, duration, pendingSeek, playing, if (live) "${index + 1}/${items.size}" else null)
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
        val f = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) { clock = f.format(Date()); delay(15_000) }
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
                T("◀ ▶ 10s · segure para ir mais rápido", 12, C.Dim)
                Spacer(Modifier.width(16.dp))
                T(fmtTime(duration), 14, C.Muted)
            }
        }
    }
}
