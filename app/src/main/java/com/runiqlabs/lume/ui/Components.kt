package com.runiqlabs.lume.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.runiqlabs.lume.data.Lang
import com.runiqlabs.lume.data.Tmdb
import kotlinx.coroutines.delay

object C {
    val Bg = Color(0xFF0B0F17)
    val Surface = Color(0xFF121826)
    val Surface2 = Color(0xFF1A2133)
    val Border = Color(0xFF222B44)
    val Amber = Color(0xFFF5B13D)
    val AmberLight = Color(0xFFFFD27A)
    val Text = Color(0xFFF4EFE6)
    val Muted = Color(0xFFA9B1C2)
    val Dim = Color(0xFF6E789A)
    val Scrim = Color(0xCC0B0F17)
}

@Composable
fun T(
    text: String,
    size: Int = 16,
    color: Color = C.Text,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = size.sp, fontWeight = weight, textAlign = align, lineHeight = (size * 1.3f).sp),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Lembra qual item estava selecionado para voltar nele ao sair de uma tela. */
object FocusMemory {
    var pending: String? = null
}

/** Caixa que o controle remoto consegue selecionar e apertar OK (e segurar OK). */
@Composable
fun TvBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    focusKey: String? = null,
    onFocused: (() -> Unit)? = null,
    onLongClick: ((FocusRequester) -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var longFired by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val fr = focusRequester ?: remember { FocusRequester() }
    if (focusKey != null && FocusMemory.pending == focusKey) {
        LaunchedEffect(focusKey) {
            if (FocusMemory.pending == focusKey) {
                delay(60)
                runCatching { fr.requestFocus() }
                FocusMemory.pending = null
            }
        }
    }
    Box(
        modifier
            .focusRequester(fr)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused?.invoke()
            }
            .onPreviewKeyEvent { e ->
                if (onLongClick == null) return@onPreviewKeyEvent false
                val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!ok) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> if (e.nativeKeyEvent.repeatCount >= 1) {
                        if (!longFired) { longFired = true; onLongClick(fr) }
                        true
                    } else false
                    KeyEventType.KeyUp -> if (longFired) { longFired = false; true } else false
                    else -> false
                }
            }
            .clickable(interactionSource = interaction, indication = null) {
                if (focusKey != null) FocusMemory.pending = focusKey
                onClick()
            },
        content = { content(focused) },
    )
}

// ---------- Menu de "segurar OK" ----------
data class MenuOption(val label: String, val action: () -> Unit)
data class MenuReq(val title: String, val options: List<MenuOption>, val restore: FocusRequester?, val waitRelease: Boolean = true)

object ItemMenu {
    var current by mutableStateOf<MenuReq?>(null)
    var restore: FocusRequester? = null
    /** waitRelease = true quando o menu abre segurando o OK (espera soltar antes de aceitar). */
    fun open(title: String, options: List<MenuOption>, restore: FocusRequester?, waitRelease: Boolean = true) {
        this.restore = restore
        current = MenuReq(title, options, restore, waitRelease)
    }
    fun close() { current = null }
}

@Composable
fun LumeLogo(size: Dp, color: Color = C.Amber, play: Color = C.AmberLight) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width / 120f
        val l = Path().apply { moveTo(36 * s, 26 * s); lineTo(36 * s, 88 * s); lineTo(94 * s, 88 * s) }
        drawPath(l, color, style = Stroke(width = 14 * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val t = Path().apply { moveTo(56 * s, 36 * s); lineTo(56 * s, 70 * s); lineTo(84 * s, 53 * s); close() }
        drawPath(t, play)
        drawPath(t, play, style = Stroke(width = 6 * s, join = StrokeJoin.Round))
    }
}

@Composable
fun Spinner(size: Dp = 36.dp) {
    val t = rememberInfiniteTransition(label = "spin")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "a")
    Canvas(Modifier.size(size).graphicsLayer { rotationZ = angle }) {
        drawArc(C.Amber, 0f, 270f, false, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
fun LangBadge(lang: Lang, modifier: Modifier = Modifier) {
    val (bg, label) = when (lang) {
        Lang.DUB -> C.Amber to "DUB"
        Lang.LEG -> C.Text to "LEG"
    }
    Box(modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        T(label, 10, C.Bg, FontWeight.Bold)
    }
}

@Composable
fun RatingBadge(rating: String, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(5.dp)).background(Color(0xD90B0F17)).padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("★", 10, C.Amber, FontWeight.Bold)
        T(" $rating", 10, C.Text, FontWeight.SemiBold)
    }
}

/** Pílula de botão (menus, abas, ações). */
@Composable
fun Pill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    primary: Boolean = false,
    focusRequester: FocusRequester? = null,
    focusKey: String? = null,
    onFocused: (() -> Unit)? = null,
    icon: (@Composable (Color) -> Unit)? = null,
) {
    TvBox(onClick, modifier, focusRequester, focusKey, onFocused) { f ->
        val bg = when {
            f -> C.Amber
            primary -> C.Text
            selected -> C.Surface2
            else -> Color.Transparent
        }
        val fg = when {
            f || primary -> C.Bg
            selected -> C.Text
            else -> C.Muted
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(bg)
                .border(1.dp, if (selected && !f) C.Border else Color.Transparent, RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            icon?.invoke(fg)
            T(label, 14, fg, if (f || selected || primary) FontWeight.SemiBold else FontWeight.Normal)
        }
    }
}

@Composable
fun PlayIcon(color: Color, size: Dp = 12.dp) {
    Canvas(Modifier.size(size)) {
        val p = Path().apply { moveTo(this@Canvas.size.width * 0.15f, 0f); lineTo(this@Canvas.size.width, this@Canvas.size.height / 2); lineTo(this@Canvas.size.width * 0.15f, this@Canvas.size.height); close() }
        drawPath(p, color)
    }
}

@Composable
fun SearchIcon(color: Color, size: Dp = 16.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        drawCircle(color, radius = w * 0.32f, center = androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.42f), style = Stroke(w * 0.12f))
        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.66f, w * 0.66f), androidx.compose.ui.geometry.Offset(w * 0.92f, w * 0.92f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
    }
}

@Composable
fun GearIcon(color: Color, size: Dp = 16.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val c = androidx.compose.ui.geometry.Offset(w / 2, w / 2)
        drawCircle(color, radius = w * 0.2f, center = c, style = Stroke(w * 0.11f))
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val p1 = androidx.compose.ui.geometry.Offset((c.x + Math.cos(a) * w * 0.32).toFloat(), (c.y + Math.sin(a) * w * 0.32).toFloat())
            val p2 = androidx.compose.ui.geometry.Offset((c.x + Math.cos(a) * w * 0.46).toFloat(), (c.y + Math.sin(a) * w * 0.46).toFloat())
            drawLine(color, p1, p2, strokeWidth = w * 0.12f, cap = StrokeCap.Round)
        }
    }
}

/** Busca a capa bonita do TMDB; enquanto isso mostra a da lista. */
@Composable
fun rememberPoster(kind: String, tmdbId: String?, title: String, year: Int?, fallback: String?, norm: String? = null): String? {
    if (!Tmdb.enabled) return fallback
    val cached = Tmdb.cached(kind, tmdbId, title, year, norm)
    if (cached != null) return cached.ifEmpty { fallback }
    val state = produceState<String?>(initialValue = fallback, kind, tmdbId, title) {
        delay(250) // não busca enquanto você só está passando rápido
        Tmdb.poster(kind, tmdbId, title, year, norm)?.let { value = it }
    }
    return state.value
}

@Composable
fun Poster(url: String?, title: String, modifier: Modifier = Modifier, widthPx: Int = 240, heightPx: Int = 360, crop: Boolean = true) {
    val ctx = LocalContext.current
    Box(modifier.background(C.Surface2), contentAlignment = Alignment.Center) {
        T(title, 12, C.Dim, maxLines = 3, align = TextAlign.Center, modifier = Modifier.padding(8.dp))
        if (url != null) {
            AsyncImage(
                model = remember(url) { ImageRequest.Builder(ctx).data(url).size(widthPx, heightPx).crossfade(false).build() },
                contentDescription = title,
                contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun PosterCard(
    title: String,
    image: String?,
    lang: Lang? = null,
    sub: String? = null,
    width: Dp? = 112.dp,
    progress: Float? = null,
    focusKey: String? = null,
    focusRequester: FocusRequester? = null,
    onFocused: (() -> Unit)? = null,
    onLongClick: ((FocusRequester) -> Unit)? = null,
    rating: String? = null,
    onClick: () -> Unit,
) {
    TvBox(onClick, (if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).padding(4.dp), focusRequester, focusKey, onFocused, onLongClick) { f ->
        val scale by animateFloatAsState(if (f) 1.07f else 1f, tween(140), label = "scale")
        Column(Modifier.graphicsLayer { scaleX = scale; scaleY = scale; clip = false }) {
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(shape)
                    .border(if (f) 2.dp else 1.dp, if (f) C.Amber else C.Border, shape)
            ) {
                Poster(image, title, Modifier.fillMaxSize())
                if (lang != null) LangBadge(lang, Modifier.align(Alignment.TopStart).padding(6.dp))
                if (rating != null) RatingBadge(rating, Modifier.align(Alignment.TopEnd).padding(6.dp))
                if (progress != null && progress > 0f) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x99000000))) {
                        Box(Modifier.fillMaxWidth(progress).height(4.dp).background(C.Amber))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            T(title, 12, if (f) C.Text else C.Muted, if (f) FontWeight.SemiBold else FontWeight.Normal)
            if (sub != null) T(sub, 11, C.Dim)
        }
    }
}

@Composable
fun SideItem(label: String, count: Int?, selected: Boolean, focusRequester: FocusRequester? = null, onFocused: () -> Unit, onClick: () -> Unit) {
    TvBox(onClick, Modifier.fillMaxWidth().padding(vertical = 2.dp), focusRequester, onFocused = onFocused) { f ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (f) C.Amber else if (selected) C.Surface2 else Color.Transparent)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            T(label, 13, if (f) C.Bg else if (selected) C.Text else C.Muted, if (f || selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
            if (count != null) T(count.toString(), 11, if (f) C.Bg else C.Dim)
        }
    }
}

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun fmtLeft(position: Long, duration: Long): String {
    val left = ((duration - position) / 60000).coerceAtLeast(1)
    return if (left >= 60) "faltam ${left / 60}h${"%02d".format(left % 60)}" else "faltam $left min"
}
