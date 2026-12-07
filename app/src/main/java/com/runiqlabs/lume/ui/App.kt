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
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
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
}

class Nav(private val stack: SnapshotStateList<Route>) {
    val top get() = stack.last()
    val depth get() = stack.size
    fun go(r: Route) { stack.add(r) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replaceTop(r: Route) { stack[stack.lastIndex] = r }
}

@Composable
fun LumeApp() {
    val lib by Library.state.collectAsState()
    var loggedIn by remember { mutableStateOf(Prefs.loggedIn) }
    val stack = remember { mutableStateListOf<Route>(Route.Home) }
    val nav = remember { Nav(stack) }
    val holder = rememberSaveableStateHolder()
    var update by remember { mutableStateOf<Updater.Info?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(loggedIn) {
        if (loggedIn) {
            val x = Session.open()
            Library.loadCache()
            Library.refresh(x)
        }
    }
    LaunchedEffect(Unit) {
        delay(5000)
        update = Updater.check()
    }

    Box(Modifier.fillMaxSize().background(C.Bg)) {
        when {
            !loggedIn -> LoginScreen(onDone = { loggedIn = true })
            !lib.ready -> LoadingScreen(lib, onRetry = { scope.launch { Library.refresh(Session.open()) } }, onLogout = {
                Prefs.logout(); Library.clear(); loggedIn = false
            })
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
                            onCheckUpdate = { scope.launch { update = Updater.check() ?: Updater.Info("", "", "") } },
                            onLogout = {
                                Prefs.logout(); Library.clear(); Store.clearProgress()
                                stack.clear(); stack.add(Route.Home); loggedIn = false
                            },
                        )
                    }
                }
            }
        }
        ItemMenuOverlay()
        update?.let { info -> UpdateDialog(info, onClose = { update = null }) }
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
    LaunchedEffect(req) { delay(60); runCatching { first.requestFocus() } }
    BackHandler { ItemMenu.close() }
    Box(Modifier.fillMaxSize().background(C.Scrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(360.dp).clip(RoundedCornerShape(18.dp)).background(C.Surface)
                .border(1.dp, C.Border, RoundedCornerShape(18.dp)).padding(20.dp)
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            T(req.title, 18, weight = FontWeight.SemiBold, maxLines = 2)
            Spacer(Modifier.height(4.dp))
            req.options.forEachIndexed { i, opt ->
                TvBox(onClick = { ItemMenu.close(); opt.action() }, Modifier.fillMaxWidth(), if (i == 0) first else null) { f ->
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
fun LoginScreen(onDone: () -> Unit) {
    var server by remember { mutableStateOf(Prefs.server.ifBlank { "http://" }) }
    var user by remember { mutableStateOf(Prefs.user) }
    var pass by remember { mutableStateOf(Prefs.pass) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); runCatching { first.requestFocus() } }

    Row(Modifier.fillMaxSize().padding(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LumeLogo(72.dp)
            T("Lume Player", 36, weight = FontWeight.SemiBold)
            T("Entre com os dados que o seu fornecedor mandou (formato Xtream).", 15, C.Muted, maxLines = 3)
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
                        Prefs.server = x.base; Prefs.user = user.trim(); Prefs.pass = pass.trim()
                        onDone()
                    } else error = err
                }
            }, primary = true)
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
fun LoadingScreen(lib: Lib, onRetry: () -> Unit, onLogout: () -> Unit) {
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
                Pill("Trocar lista", onLogout)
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
                T("Você já está na versão mais nova", 20, weight = FontWeight.SemiBold)
                T("Versão ${BuildConfig.VERSION_NAME}", 14, C.Muted)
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
