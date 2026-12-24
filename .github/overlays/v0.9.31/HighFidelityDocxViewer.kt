package com.nerdora.player.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nerdora.player.model.DocumentRef

private const val DOCX_MAX_BYTES = 50L * 1024 * 1024
private const val DOCX_MIME =
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

/**
 * Leitor de Word (DOCX) v0.9.31: mesmo motor docx-renderer e fontes da
 * v0.9.5, mas o arquivo chega por fluxo local (sem base64 na memória), a
 * página abre ajustada à largura da tela e o zoom é por botões −/+ com
 * volta ao ajuste, dentro da própria página do leitor.
 */
@Composable
fun HighFidelityDocxViewer(context: Context, document: DocumentRef) {
    var stage by remember(document.uri) { mutableStateOf("lendo") }
    var renderError by remember(document.uri) { mutableStateOf<String?>(null) }
    var rendered by remember(document.uri) { mutableStateOf(false) }
    var page by remember(document.uri) { mutableIntStateOf(1) }
    var pages by remember(document.uri) { mutableIntStateOf(0) }
    var webView by remember(document.uri) { mutableStateOf<android.webkit.WebView?>(null) }

    DisposableEffect(document.uri) {
        onDispose {
            runCatching { webView?.removeJavascriptInterface("NerdoraDoc") }
            runCatching { webView?.stopLoading() }
            runCatching { webView?.destroy() }
            webView = null
        }
    }

    // Limite conferido antes de abrir qualquer fluxo do arquivo.
    val sizeError = when {
        document.sizeBytes > DOCX_MAX_BYTES ->
            "Este DOCX tem mais de 50 MB, acima do limite do leitor interno. " +
                "Use “Abrir em outro app” no topo para este arquivo."
        else -> null
    }
    val failure = sizeError ?: renderError
    if (failure != null) {
        Column(
            Modifier.fillMaxSize().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(48.dp))
            Text("Não foi possível renderizar este DOCX", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Text(failure, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                "Você ainda pode usar “Abrir em outro app” no topo. O Nerdora não envia o documento para a internet.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }
        return
    }

    Box(Modifier.fillMaxSize()) {
        key(document.uri) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    createDocumentWebView(
                        context = ctx,
                        document = document,
                        viewerPath = "/docx/viewer.html",
                        documentMimeType = DOCX_MIME,
                        bridge = DocumentBridge(
                            onProgressCallback = { stage = it },
                            onRenderedCallback = { count ->
                                pages = count
                                page = page.coerceIn(1, count)
                                rendered = true
                            },
                            onPageCallback = { current, total ->
                                pages = total
                                page = current.coerceIn(1, total)
                            },
                            onErrorCallback = { renderError = it },
                        ),
                    ).also { webView = it }
                }
            )
        }

        if (!rendered) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = MaterialTheme.shapes.large,
                tonalElevation = 6.dp
            ) {
                Column(
                    Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text(documentStageLabel(stage), fontSize = 12.sp)
                    Text(
                        "Leitura local • nenhuma informação é enviada",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (rendered && pages > 0) {
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                shape = MaterialTheme.shapes.large,
                tonalElevation = 5.dp
            ) {
                Text(
                    "$page / $pages",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    fontSize = 11.sp
                )
            }
        }
    }
}
