package com.runiqlabs.lume.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.runiqlabs.lume.BuildConfig
import com.runiqlabs.lume.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class PlayItem(
    val kind: String,            // movie | episode | live
    val streamId: String,
    val ext: String,
    val title: String,
    val subtitle: String = "",
    val poster: String? = null,
    val seriesId: String? = null,
    val season: Int = 0,
    val episode: Int = 0,
    val startAt: Long = 0,
    val num: Int = 0,
)

data class PlayRequest(val items: List<PlayItem>, val index: Int = 0)

sealed interface Route {
    val key: String
    data object Home : Route { override val key = "home" }
    data class MovieDetail(val movie: Movie) : Route { override val key = "movie:${movie.id}" }
    data class SeriesDetail(val series: Series, val focusEpisode: String? = null) : Route { override val key = "series:${series.id}" }
    data class Play(val req: PlayRequest, val id: Long = System.nanoTime()) : Route { override val key = "play:$id" }
    data object Search : Route { override val key = "search" }
    data object Settings : Route { override val key = "settings" }
    data object AddBackup : Route { override val key = "addBackup" }
}

class Nav(private val stack: SnapshotStateList<Route>) {
    val top get() = stack.last()
    val depth get() = stack.size
    fun go(r: Route) { stack.add(r) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replaceTop(r: Route) { stack[stack.lastIndex] = r }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LumeApp() {
    val lib by Library.state.collectAsState()
    var loggedIn by remember { mutableStateOf(Prefs.loggedIn) }
    var slot by remember { mutableIntStateOf(Prefs.slot) }
    val stack = remember { mutableStateListOf<Route>(Route.Home) }
    val nav = remember { Nav(stack) }
    val holder = rememberSaveableStateHolder()
    var update by remember { mutableStateOf<Updater.Info?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(loggedIn, slot) {
        if (loggedIn) {
            val x = Session.open()
            AccountState.info.value = null
            Library.loadCache()
            launch { AccountState.info.value = x.account() }
            // Abre na hora com o que está salvo; só baixa a lista de novo a cada 12 horas
            val old = System.currentTimeMillis() - Prefs.lastRefresh > 12 * 3_600_000L
            if (!Library.state.value.ready || old) Library.refresh(x)
        }
    }
    fun switchTo(n: Int) {
        if (!Prefs.hasSlot(n)) return
        Prefs.slot = n
        Library.reset()
        stack.clear(); stack.add(Route.Home)
        slot = n
    }
    LaunchedEffect(Unit) { Clock.sync() }
    LaunchedEffect(Unit) {
        delay(5000)
        update = Updater.check()
    }

    CompositionLocalProvider(androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides TvScroll) {
    Box(Modifier.fillMaxSize().background(C.Bg)) {
        LumeBackdrop()
        when {
            !loggedIn -> LoginScreen(onDone = { loggedIn = true })
            !lib.ready -> LoadingScreen(
                lib,
                onRetry = { scope.launch { Library.refresh(Session.open()) } },
                onLogout = { Prefs.logout(); Library.clear(); loggedIn = Prefs.loggedIn; slot = Prefs.slot },
                onBackup = if (Prefs.hasSlot(if (slot == 1) 2 else 1)) ({ switchTo(if (slot == 1) 2 else 1) }) else null,
            )
            else -> {
                BackHandler(enabled = nav.depth > 1) { nav.back() }
                val top = nav.top
                holder.SaveableStateProvider(top.key) {
                    when (top) {
                        is Route.Home -> HomeScreen(lib, nav)
                        is Route.MovieDetail -> MovieDetailScreen(top.movie, nav)
                        is Route.SeriesDetail -> SeriesDetailScreen(top.series, top.focusEpisode, nav)
                        is Route.Play -> PlayerScreen(top.req, onExit = { nav.back() }, onOpen = { nav.replaceTop(it) })
                        is Route.Search -> SearchScreen(lib, nav)
                        is Route.Settings -> SettingsScreen(
                            nav,
                            onCheckUpdate = { scope.launch { update = Updater.check() ?: Updater.Info("", Updater.lastError ?: "", "") } },
                            onLogout = {
                                Prefs.logout(); Library.clear()
                                stack.clear(); stack.add(Route.Home)
                                loggedIn = Prefs.loggedIn; slot = Prefs.slot
                            },
                            onSwitch = { switchTo(it) },
                        )
                        is Route.AddBackup -> LoginScreen(slot = 2, onDone = { nav.back() }, onCancel = { nav.back() })
                    }
                }
            }
        }
        ItemMenuOverlay()
        update?.let { info -> UpdateDialog(info, onClose = { update = null }) }
    }
    }
}

/** Fundo discreto: um brilho âmbar bem suave e o logo do Lume grande, quase transparente. */
@Composable
private fun LumeBackdrop() {
    Box(Modifier.fillMaxSize()) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = androidx.compose.ui.graphics.Brush.radialGradient(
                    listOf(C.Amber.copy(alpha = 0.07f), androidx.compose.ui.graphics.Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.92f, size.height * 0.95f),
                    radius = size.height * 0.9f,
                ),
                radius = size.height * 0.9f,
                center = androidx.compose.ui.geometry.Offset(size.width * 0.92f, size.height * 0.95f),
            )
        }
        Box(Modifier.align(Alignment.BottomEnd).offset(x = 90.dp, y = 110.dp).graphicsLayer { alpha = 0.045f }) {
            LumeLogo(560.dp, C.Amber, C.AmberLight)
        }
    }
}

/** Rolagem de TV: só mexe a tela quando o item sai da área visível, deixando uma folga nas bordas. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private val TvScroll = object : androidx.compose.foundation.gestures.BringIntoViewSpec {
    override val scrollAnimationSpec: androidx.compose.animation.core.AnimationSpec<Float> =
        androidx.compose.animation.core.tween(durationMillis = 190, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0f, 0f, 1f))

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val pad = (containerSize * 0.12f).coerceAtMost(90f * 2.5f)
        val trailing = offset + size
        return when {
            size > containerSize - 2 * pad -> offset - pad           // item grande: alinha no topo
            offset < pad -> offset - pad                             // passou do topo: sobe o mínimo
            trailing > containerSize - pad -> trailing - (containerSize - pad) // passou do fim: desce o mínimo
            else -> 0f                                               // já está visível: não mexe
        }
    }
}

// ---------------- Menu de segurar OK ----------------
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun ItemMenuOverlay() {
    val req = ItemMenu.current
    LaunchedEffect(req) {
        if (req == null) {
            val r = ItemMenu.restore ?: return@LaunchedEffect
            delay(60)
            runCatching { r.requestFocus() }
            ItemMenu.restore = null
        }
    }
    if (req == null) return
    val first = remember(req) { FocusRequester() }
    // O OK que abriu o menu ainda está apertado: só vale o próximo OK depois de soltar
    var released by remember(req) { mutableStateOf(!req.waitRelease) }
    val openedAt = remember(req) { System.currentTimeMillis() }
    LaunchedEffect(req) { delay(60); runCatching { first.requestFocus() } }
    BackHandler { ItemMenu.close() }
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(360.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface)
                .border(1.dp, C.Border, RoundedCornerShape(18.dp)).padding(20.dp)
                .focusProperties { exit = { FocusRequester.Cancel } }
                .onPreviewKeyEvent { e ->
                    val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                    if (!ok) return@onPreviewKeyEvent false
                    if (!released) {
                        if (e.type == KeyEventType.KeyUp) released = true
                        true
                    } else e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0
                }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            T(req.title, 18, weight = FontWeight.SemiBold, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            req.options.forEachIndexed { i, opt ->
                TvBox(onClick = {
                    if (released && (!req.waitRelease || System.currentTimeMillis() - openedAt > 350)) { ItemMenu.close(); opt.action() }
                }, Modifier.fillMaxWidth(), if (i == 0) first else null) { f ->
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (f) C.Amber else C.Surface2).padding(horizontal = 14.dp, vertical = 10.dp)
                    ) { T(opt.label, 15, if (f) C.Bg else C.Text, if (f) FontWeight.SemiBold else FontWeight.Normal) }
                }
            }
        }
    }
}

// ---------------- Login ----------------
@Composable
fun LoginScreen(slot: Int = Prefs.slot, onDone: () -> Unit, onCancel: (() -> Unit)? = null) {
    var server by remember { mutableStateOf(Prefs.serverOf(slot).ifBlank { "http://" }) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { first.requestFocus() } }

    Row(Modifier.fillMaxSize().padding(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LumeLogo(72.dp)
            T(if (slot == 2) "Lista reserva" else "Lume Player", 36, weight = FontWeight.SemiBold)
            T(
                if (slot == 2) "Cadastre uma segunda lista. Se a principal cair, você troca com um clique nos Ajustes."
                else "Entre com os dados que o seu fornecedor mandou (formato Xtream).",
                15, C.Muted, maxLines = 3,
            )
            T("Seus dados ficam só neste aparelho.", 13, C.Dim)
        }
        Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LumeField("Servidor (URL)", server, { server = it }, KeyboardType.Uri, Modifier.focusRequester(first))
            LumeField("Usuário", user, { user = it }, KeyboardType.Text)
            LumeField("Senha", pass, { pass = it }, KeyboardType.Password, password = true)
            if (error != null) T(error!!, 13, C.AmberLight, maxLines = 3)
            if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Spinner(22.dp); T("Conferindo…", 14, C.Muted)
            } else Pill("Entrar", onClick = {
                busy = true; error = null
                scope.launch {
                    val x = Xtream(server, user.trim(), pass.trim())
                    val err = x.auth()
                    busy = false
                    if (err == null) {
                        Prefs.saveCreds(slot, x.base, user.trim(), pass.trim())
                        onDone()
                    } else error = err
                }
            }, primary = true)
            if (onCancel != null && !busy) Pill("Cancelar", onCancel)
        }
    }
}

@Composable
fun LumeField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType,
    modifier: Modifier = Modifier,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ImeAction.Next),
        modifier = modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = C.Text,
            unfocusedTextColor = C.Text,
            focusedBorderColor = C.Amber,
            unfocusedBorderColor = C.Border,
            focusedLabelColor = C.Amber,
            unfocusedLabelColor = C.Muted,
            cursorColor = C.Amber,
            focusedContainerColor = C.Surface,
            unfocusedContainerColor = C.Surface,
        ),
    )
}

// ---------------- Carregando ----------------
@Composable
fun LoadingScreen(lib: Lib, onRetry: () -> Unit, onLogout: () -> Unit, onBackup: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        LumeLogo(80.dp)
        Spacer(Modifier.height(16.dp))
        if (lib.error == null) {
            Spinner()
            Spacer(Modifier.height(14.dp))
            T(lib.message, 15, C.Muted)
            T("Só a primeira vez demora. Depois abre na hora.", 12, C.Dim)
        } else {
            T(lib.error, 15, C.AmberLight, maxLines = 3)
            Spacer(Modifier.height(14.dp))
            val fr = remember { FocusRequester() }
            LaunchedEffect(Unit) { delay(80); runCatching { fr.requestFocus() } }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Tentar de novo", onRetry, primary = true, focusRequester = fr)
                if (onBackup != null) Pill("Usar a outra lista", onBackup)
                Pill("Sair desta lista", onLogout)
            }
        }
    }
}

// ---------------- Atualização ----------------
@Composable
fun UpdateDialog(info: Updater.Info, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var apk by remember { mutableStateOf<java.io.File?>(null) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { fr.requestFocus() } }
    BackHandler { onClose() }

    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(460.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface)
                .border(1.dp, C.Border, RoundedCornerShape(18.dp)).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (info.apkUrl.isEmpty()) {
                val failed = info.notes.isNotBlank()
                T(if (failed) "Não consegui verificar agora" else "Você já está na versão mais nova", 20, weight = FontWeight.SemiBold)
                T("Versão ${BuildConfig.VERSION_NAME}", 14, C.Muted)
                if (failed) T("Motivo: ${info.notes}. Tente de novo em alguns minutos ou use o Downloader com o código 2592155.", 13, C.AmberLight, maxLines = 3)
                Pill("Ok", onClose, primary = true, focusRequester = fr)
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LumeLogo(34.dp)
                T("Nova versão disponível — v${info.version}", 20, weight = FontWeight.SemiBold)
            }
            T("Você está na v${BuildConfig.VERSION_NAME}. O que mudou:", 13, C.Muted)
            T(info.notes.ifBlank { "Melhorias e correções." }, 14, C.Text, maxLines = 8)
            if (msg != null) T(msg!!, 13, C.AmberLight, maxLines = 4)
            val p = progress
            if (p != null && apk == null) {
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.Border)) {
                    Box(Modifier.fillMaxWidth(p).height(6.dp).background(C.Amber))
                }
                T("Baixando… ${(p * 100).toInt()}%", 13, C.Muted)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill(if (apk != null) "Instalar" else "Atualizar", onClick = {
                        val file = apk
                        if (file != null) {
                            when (Updater.install(ctx, file)) {
                                Updater.InstallResult.STARTED -> msg = "Confirme a instalação na tela que abriu."
                                Updater.InstallResult.NEED_PERMISSION -> {
                                    msg = if (Updater.openPermission(ctx))
                                        "Ative \"Permitir desta fonte\" para o Lume Player, volte e aperte Instalar."
                                    else "Vá em Configurações › Apps › Acesso especial › Instalar apps desconhecidos e libere o Lume Player."
                                }
                                Updater.InstallResult.FAILED -> msg = "Não consegui abrir o instalador."
                            }
                        } else {
                            progress = 0f
                            scope.launch {
                                runCatching { Updater.download(ctx, info) { progress = it } }
                                    .onSuccess { f ->
                                        apk = f; progress = null
                                        if (Updater.install(ctx, f) == Updater.InstallResult.NEED_PERMISSION) {
                                            msg = if (Updater.openPermission(ctx))
                                                "Só na primeira vez: ative \"Permitir desta fonte\" para o Lume Player, volte e aperte Instalar."
                                            else "Libere o Lume Player em Configurações › Apps › Acesso especial › Instalar apps desconhecidos."
                                        }
                                    }
                                    .onFailure { progress = null; msg = "Falhou o download (${it.message}). Tente de novo." }
                            }
                        }
                    }, primary = true, focusRequester = fr)
                    Pill("Depois", onClose)
                }
            }
        }
    }
}
