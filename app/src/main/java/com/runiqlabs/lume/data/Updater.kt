package com.runiqlabs.lume.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.runiqlabs.lume.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Atualização direto do GitHub: o app confere se tem versão nova e instala. */
object Updater {
    data class Info(val version: String, val notes: String, val apkUrl: String)

    enum class InstallResult { STARTED, NEED_PERMISSION, FAILED }

    private fun parts(v: String) = v.trimStart('v', 'V').split('.').map { it.toIntOrNull() ?: 0 }

    private fun newer(remote: String, local: String): Boolean {
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Motivo da última falha ao verificar (null = deu certo). */
    @Volatile var lastError: String? = null

    suspend fun check(): Info? = withContext(Dispatchers.IO) {
        lastError = null
        // 1º caminho: API do GitHub (traz a lista do que mudou)
        val api = runCatching {
            val url = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"
            Http.client.newCall(Http.request(url).newBuilder().header("Accept", "application/vnd.github+json").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("GitHub respondeu ${r.code}")
                val o = LumeJson.parseToJsonElement(r.body?.string() ?: "{}").obj() ?: throw IOException("resposta vazia")
                val tag = o.s("tag_name") ?: throw IOException("sem versão")
                val apk = o["assets"].arr()?.mapNotNull { it.obj() }
                    ?.firstOrNull { it.s("name")?.endsWith(".apk") == true }?.s("browser_download_url")
                    ?: "https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/$tag/Lume-Player.apk"
                Triple(tag, o.s("body")?.trim() ?: "", apk)
            }
        }
        // 2º caminho: a página "latest" do GitHub (não tem limite de consultas)
        val found = api.getOrNull() ?: runCatching {
            val noRedirect = Http.client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            noRedirect.newCall(Http.request("https://github.com/${BuildConfig.UPDATE_REPO}/releases/latest")).execute().use { r ->
                val loc = r.header("Location") ?: throw IOException("GitHub respondeu ${r.code}")
                val tag = loc.substringAfterLast("/tag/", "").ifBlank { throw IOException("sem versão") }
                Triple(tag, "", "https://github.com/${BuildConfig.UPDATE_REPO}/releases/download/$tag/Lume-Player.apk")
            }
        }.onFailure { e ->
            lastError = api.exceptionOrNull()?.message ?: e.message ?: "sem conexão"
        }.getOrNull() ?: return@withContext null

        val (tag, notes, apk) = found
        if (!newer(tag, BuildConfig.VERSION_NAME)) null else Info(tag.trimStart('v'), notes, apk)
    }

    suspend fun download(ctx: Context, info: Info, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "Lume-Player-${info.version}.apk")
        Http.client.newCall(Http.request(info.apkUrl)).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: -1L
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        read += n
                        if (total > 0) onProgress(read.toFloat() / total)
                    }
                }
            }
        }
        out
    }

    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openPermission(ctx: Context): Boolean = try {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    fun install(ctx: Context, apk: File): InstallResult {
        if (!canInstall(ctx)) return InstallResult.NEED_PERMISSION
        return try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            InstallResult.STARTED
        } catch (e: Exception) {
            InstallResult.FAILED
        }
    }
}
