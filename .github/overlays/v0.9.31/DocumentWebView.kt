package com.nerdora.player.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.nerdora.player.model.DocumentRef
import java.io.ByteArrayInputStream

/**
 * Transporte local dos leitores de documento (v0.9.31).
 *
 * O WebView carrega https://nerdora.local/<leitor>/viewer.html, mas nada sai
 * do aparelho: shouldInterceptRequest responde tudo localmente —
 *  - /docx/... e /xlsx/... vêm de assets/docx_renderer e assets/xlsx_renderer;
 *  - /documento é o fluxo (stream) do arquivo escolhido, sem carregar o
 *    documento inteiro na memória nem converter para base64;
 *  - qualquer outro host/caminho recebe 403. Rede continua bloqueada
 *    (blockNetworkLoads) e navegação para fora é recusada.
 *
 * A ponte JavaScript só carrega eventos (progresso, renderizado, página,
 * erro) — nenhum dado do arquivo passa por ela.
 */
internal const val DOCUMENT_HOST = "nerdora.local"

internal class DocumentBridge(
    private val onProgressCallback: (String) -> Unit,
    private val onRenderedCallback: (Int) -> Unit,
    private val onPageCallback: (Int, Int) -> Unit,
    private val onErrorCallback: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onProgress(stage: String?) {
        val value = stage?.takeIf { it.isNotBlank() } ?: return
        main.post { onProgressCallback(value) }
    }

    @JavascriptInterface
    fun onRendered(count: Int) {
        main.post { onRenderedCallback(count.coerceAtLeast(1)) }
    }

    @JavascriptInterface
    fun onPageChanged(page: Int, total: Int) {
        main.post { onPageCallback(page.coerceAtLeast(1), total.coerceAtLeast(1)) }
    }

    @JavascriptInterface
    fun onError(message: String?) {
        main.post {
            onErrorCallback(
                message?.takeIf { it.isNotBlank() } ?: "Falha ao abrir o documento."
            )
        }
    }
}

internal class DocumentInterceptClient(
    private val context: Context,
    private val documentUri: Uri,
    private val documentMimeType: String,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        // Só a página local do leitor pode carregar; link externo não navega.
        return request?.url?.host != DOCUMENT_HOST
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse {
        val url = request?.url ?: return blocked()
        if (url.scheme != "https" || url.host != DOCUMENT_HOST) return blocked()
        val path = url.path ?: return blocked()

        return when {
            path == "/documento" -> serveDocument()
            path.startsWith("/docx/") -> serveAsset("docx_renderer", path.removePrefix("/docx/"))
            path.startsWith("/xlsx/") -> serveAsset("xlsx_renderer", path.removePrefix("/xlsx/"))
            else -> blocked()
        }
    }

    private fun serveDocument(): WebResourceResponse {
        val stream = runCatching {
            context.contentResolver.openInputStream(documentUri)
        }.getOrNull() ?: return notFound()
        return WebResourceResponse(documentMimeType, null, stream).apply {
            setResponseHeaders(
                mapOf(
                    "Cache-Control" to "no-store",
                    "Access-Control-Allow-Origin" to "https://$DOCUMENT_HOST",
                )
            )
        }
    }

    private fun serveAsset(root: String, relative: String): WebResourceResponse {
        if (relative.isBlank() || relative.contains("..")) return blocked()
        val stream = runCatching { context.assets.open("$root/$relative") }.getOrNull()
            ?: return notFound()
        return WebResourceResponse(mimeFor(relative), "utf-8", stream).apply {
            setResponseHeaders(mapOf("Cache-Control" to "no-store"))
        }
    }

    private fun blocked(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Bloqueado",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(ByteArray(0)),
        )

    private fun notFound(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            404,
            "Não encontrado",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(ByteArray(0)),
        )

    private fun mimeFor(path: String): String =
        when (path.substringAfterLast('.', "").lowercase()) {
            "html", "htm" -> "text/html"
            "js", "mjs" -> "text/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            "png" -> "image/png"
            "svg" -> "image/svg+xml"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
}

/**
 * Cria o WebView do leitor já fechado para rede: sem acesso a arquivo ou
 * conteúdo do aparelho, sem armazenamento DOM e com zoom próprio da página
 * (botões −/+), sem os controles genéricos do WebView brigando com a rolagem.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun createDocumentWebView(
    context: Context,
    document: DocumentRef,
    viewerPath: String,
    documentMimeType: String,
    bridge: DocumentBridge,
): WebView = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.blockNetworkLoads = true
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = false
    settings.builtInZoomControls = false
    settings.displayZoomControls = false
    settings.setSupportZoom(false)
    settings.defaultTextEncodingName = "utf-8"
    addJavascriptInterface(bridge, "NerdoraDoc")
    webChromeClient = WebChromeClient()
    webViewClient = DocumentInterceptClient(context, document.uri, documentMimeType)
    loadUrl("https://$DOCUMENT_HOST$viewerPath")
}

/** Rótulo humano da etapa de abertura reportada pelo leitor. */
internal fun documentStageLabel(stage: String): String = when (stage) {
    "lendo" -> "Lendo arquivo…"
    "interpretando" -> "Interpretando documento…"
    "desenhando" -> "Desenhando páginas…"
    else -> "Abrindo documento…"
}
