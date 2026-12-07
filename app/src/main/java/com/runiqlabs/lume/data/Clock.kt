package com.runiqlabs.lume.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Relógio certo sozinho:
 * - acerta os minutos pela hora da internet (se o relógio do Mi Box estiver adiantado/atrasado);
 * - no Brasil usa o fuso sem horário de verão (o Mi Box às vezes tem o fuso antigo e adianta 1 hora).
 */
object Clock {
    @Volatile private var offsetMs = 0L

    private val zone: TimeZone by lazy {
        val id = TimeZone.getDefault().id
        when (id) {
            "America/Sao_Paulo", "America/Bahia", "America/Fortaleza", "America/Recife", "America/Belem",
            "America/Maceio", "America/Araguaina", "America/Santarem", "Brazil/East" -> TimeZone.getTimeZone("GMT-03:00")
            "America/Manaus", "America/Cuiaba", "America/Campo_Grande", "America/Porto_Velho",
            "America/Boa_Vista", "Brazil/West" -> TimeZone.getTimeZone("GMT-04:00")
            "America/Rio_Branco", "America/Eirunepe", "Brazil/Acre" -> TimeZone.getTimeZone("GMT-05:00")
            "America/Noronha", "Brazil/DeNoronha" -> TimeZone.getTimeZone("GMT-02:00")
            else -> TimeZone.getDefault()
        }
    }

    /** Pega a hora certa de um servidor da internet (cabeçalho Date). */
    suspend fun sync() = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("https://www.google.com/generate_204").head().header("User-Agent", Http.UA).build()
            val t0 = System.currentTimeMillis()
            Http.client.newCall(req).execute().use { r ->
                val date = r.headers.getDate("Date") ?: return@use
                val t1 = System.currentTimeMillis()
                val diff = date.time - (t0 + t1) / 2
                // só corrige diferenças grandes (o Date tem precisão de 1 segundo)
                offsetMs = if (kotlin.math.abs(diff) > 30_000) diff else 0L
            }
        }
    }

    fun now(): Long = System.currentTimeMillis() + offsetMs

    fun hhmm(): String = SimpleDateFormat("HH:mm", Locale("pt", "BR")).apply { timeZone = zone }.format(Date(now()))
}
