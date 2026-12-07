package com.runiqlabs.lume.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.runiqlabs.lume.BuildConfig
import com.runiqlabs.lume.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------- Busca ----------------
private sealed interface Hit {
    val key: String
    data class M(val m: Movie) : Hit { override val key = "m${m.id}" }
    data class S(val s: Series) : Hit { override val key = "s${s.id}" }
    data class Ch(val c: Channel) : Hit { override val key = "c${c.id}" }
}

@Composable
fun SearchScreen(lib: Lib, nav: Nav) {
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Hit>>(emptyList()) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); if (FocusMemory.pending == null) runCatching { fr.requestFocus() } }
    LaunchedEffect(query, lib) {
        val q = Catalog.norm(query)
        if (q.length < 2) { hits = emptyList(); return@LaunchedEffect }
        delay(300)
        hits = withContext(Dispatchers.Default) {
            val words = q.split(' ').filter { it.isNotBlank() }
            fun match(k: String) = words.all { k.contains(it) }
            val m = lib.movies.asSequence().filter { match(it.sortKey) }.take(60).map { Hit.M(it) }
            val s = lib.series.asSequence().filter { match(it.sortKey) }.take(40).map { Hit.S(it) }
            val c = lib.channels.asSequence().filter { match(it.sortKey) }.take(24).map { Hit.Ch(it) }
            (m + s + c).toList()
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            T("Buscar", 26, weight = FontWeight.SemiBold)
            LumeField("Filme, série ou canal", query, { query = it }, KeyboardType.Text, Modifier.width(420.dp).focusRequester(fr))
            if (hits.isNotEmpty()) T("${hits.size} resultados", 13, C.Dim)
        }
        Spacer(Modifier.height(14.dp))
        if (query.length >= 2 && hits.isEmpty()) T("Nada encontrado ainda…", 14, C.Dim)
        LazyVerticalGrid(GridCells.Fixed(7), contentPadding = PaddingValues(bottom = 32.dp)) {
            items(hits, key = { it.key }) { h ->
                when (h) {
                    is Hit.M -> MovieCard(h.m, nav, "search", null)
                    is Hit.S -> SeriesCard(h.s, nav, "search", null)
                    is Hit.Ch -> PosterCard(h.c.name, h.c.logo, sub = "Canal", width = null, focusKey = "search:c${h.c.id}") {
                        nav.go(Route.Play(PlayRequest(listOf(PlayItem("live", h.c.id, "", h.c.name, poster = h.c.logo, num = h.c.num)))))
                    }
                }
            }
        }
    }
}

// ---------------- Ajustes ----------------
@Composable
fun SettingsScreen(nav: Nav, onCheckUpdate: () -> Unit, onLogout: () -> Unit, onSwitch: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    val lib by Library.state.collectAsState()
    var liveTs by remember { mutableStateOf(Prefs.liveTs) }
    var confirmLogout by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(100); if (FocusMemory.pending == null) runCatching { fr.requestFocus() } }
    val account by AccountState.info.collectAsState()
    var diag by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val slot = Prefs.slot
    val other = if (slot == 1) 2 else 1

    Row(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp)) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.width(440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            T("Ajustes", 28, weight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            SettingRow("Verificar atualização", "Você está na versão ${BuildConfig.VERSION_NAME}", fr) { onCheckUpdate() }
            SettingRow("Atualizar a lista agora", if (lib.refreshing) "Atualizando…" else "Baixa filmes, séries e canais de novo") {
                Session.x?.let { x -> scope.launch { Library.refresh(x) } }
            }
            SettingRow("Formato dos canais", if (liveTs) "TS (use se algum canal travar no HLS)" else "HLS (padrão, mais estável)") {
                liveTs = !liveTs; Prefs.liveTs = liveTs
            }
            SettingRow("Limpar \"Continue assistindo\"", "Apaga onde você parou em tudo") {
                Store.clearProgress(); note = "Pronto, limpei o Continue assistindo."
            }
            SettingRow(
                "Testar a conexão",
                when {
                    testing -> "Testando sua internet e a lista… (uns 15 segundos)"
                    diag != null -> diag!!
                    else -> "Descubra se uma travada é da lista, da internet ou do app"
                },
            ) {
                if (!testing) {
                    testing = true; diag = null
                    scope.launch {
                        val x = Session.x
                        val sample = lib.movies.firstOrNull()?.let { m -> x?.movieUrl(m.id, m.ext) }
                        diag = if (x == null) "Sem lista conectada." else Diag.run(x, sample).verdict
                        testing = false
                    }
                }
            }
            if (Prefs.hasSlot(other)) {
                SettingRow(
                    if (other == 2) "Usar a lista reserva" else "Voltar para a lista principal",
                    Prefs.serverOf(other),
                ) { onSwitch(other) }
            } else {
                SettingRow("Cadastrar lista reserva", "Uma segunda lista para usar se a principal cair", focusKey = "set:backup") {
                    nav.go(Route.AddBackup)
                }
            }
            SettingRow(if (confirmLogout) "Aperte de novo para confirmar" else "Sair desta lista", "Apaga servidor, usuário e senha desta lista do aparelho") {
                if (confirmLogout) onLogout() else confirmLogout = true
            }
            note?.let { T(it, 13, C.AmberLight) }
          } }
        }
        Spacer(Modifier.width(48.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LumeLogo(64.dp)
            T("Lume Player", 22, weight = FontWeight.SemiBold)
            T("Runiq Labs", 14, C.Muted)
            Spacer(Modifier.height(10.dp))
            T("${lib.movies.size} filmes · ${lib.series.size} séries · ${lib.channels.size} canais", 13, C.Dim)
            T("${if (slot == 1) "Lista principal" else "Lista reserva"}: ${Prefs.server}", 12, C.Dim)
            val acc = account
            if (acc != null) {
                val d = acc.daysLeft
                val date = acc.expires?.let { java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale("pt", "BR")).format(java.util.Date(it)) }
                T(
                    when {
                        date == null -> "Assinatura sem data de vencimento"
                        d != null && d < 0 -> "Assinatura VENCIDA em $date"
                        else -> "Assinatura vence em $date ($d dias)"
                    },
                    13, if (d != null && d <= 7) C.AmberLight else C.Muted, FontWeight.SemiBold,
                )
            }
            T(if (Tmdb.enabled) "Capas: TMDB (atualizadas)" else "Capas: da própria lista", 12, C.Dim)
        }
    }
}

@Composable
private fun SettingRow(title: String, sub: String, fr: FocusRequester? = null, focusKey: String? = null, onClick: () -> Unit) {
    TvBox(onClick, Modifier.fillMaxWidth(), fr, focusKey) { f ->
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(if (f) C.Amber else C.Surface).padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            T(title, 15, if (f) C.Bg else C.Text, FontWeight.SemiBold)
            T(sub, 12, if (f) C.Bg.copy(alpha = 0.75f) else C.Muted, maxLines = 3)
        }
    }
}
