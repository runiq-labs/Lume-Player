package com.runiqlabs.lume.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "É a lista ou é o app?": mede a sua internet e o servidor da lista e compara. */
object Diag {
    data class Result(val internetMbps: Double?, val listMbps: Double?, val listPingMs: Long?, val verdict: String)

    private fun measure(url: String, maxBytes: Long = 12_000_000, maxMs: Long = 7000): Double? = runCatching {
        val start = System.nanoTime()
        var read = 0L
        Http.client.newCall(Http.request(url)).execute().use { r ->
            if (!r.isSuccessful) return null
            val input = r.body!!.byteStream()
            val buf = ByteArray(64 * 1024)
            while (read < maxBytes && (System.nanoTime() - start) / 1_000_000 < maxMs) {
                val n = input.read(buf)
                if (n < 0) break
                read += n
            }
        }
        val secs = (System.nanoTime() - start) / 1e9
        if (read < 200_000 || secs <= 0) null else read * 8 / secs / 1_000_000
    }.getOrNull()

    suspend fun run(x: Xtream, sampleUrl: String?): Result = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val ping = if (x.auth() == null) System.currentTimeMillis() - t0 else null
        val internet = measure("https://speed.cloudflare.com/__down?bytes=12000000")
        val list = sampleUrl?.let { measure(it) }
        val verdict = when {
            ping == null && internet == null -> "Sem internet no aparelho. Confira o Wi-Fi ou o cabo."
            ping == null -> "Sua internet está ok, mas o servidor da lista não respondeu. O problema é a lista (pode estar fora do ar)."
            list == null -> "O servidor respondeu, mas não entregou vídeo. Pode ser a lista sobrecarregada agora."
            internet != null && list < 5 && internet > list * 2.5 ->
                "Sua internet está boa (${fmt(internet)} Mbps), mas a lista está entregando só ${fmt(list)} Mbps. O gargalo é a lista, não o app."
            list < 5 -> "Tudo lento (${fmt(list)} Mbps). Vale testar o Mi Box no cabo ou mais perto do roteador."
            list < 15 -> "Bom: ${fmt(list)} Mbps dá para HD e Full HD sem travar."
            else -> "Ótimo: ${fmt(list)} Mbps dá até para 4K. Se algum vídeo travar, é aquele arquivo específico."
        }
        Result(internet, list, ping, verdict)
    }

    fun fmt(v: Double) = String.format(java.util.Locale.US, "%.0f", v)
}
