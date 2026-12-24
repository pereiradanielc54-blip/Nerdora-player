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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nerdora.player.model.DocumentRef

private const val XLSX_MAX_BYTES = 40L * 1024 * 1024
private const val XLSX_MIME =
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

/**
 * Leitor de Excel (XLSX) v0.9.31: leitor leve somente-leitura (ExcelJS +
 * grade própria) no lugar do editor FortuneSheet de 4,8 MB. O arquivo chega
 * por fluxo local, sem base64 na memória; abas, mescladas, estilos, formatos
 * e painéis congelados são desenhados pela página do leitor.
 */
@Composable
fun HighFidelityXlsxViewer(context: Context, document: DocumentRef) {
    var stage by remember(document.uri) { mutableStateOf("lendo") }
    var renderError by remember(document.uri) { mutableStateOf<String?>(null) }
    var rendered by remember(document.uri) { mutableStateOf(false) }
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
        document.sizeBytes > XLSX_MAX_BYTES ->
            "Esta planilha tem mais de 40 MB, acima do limite do leitor interno. " +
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
            Text("Não foi possível renderizar esta planilha", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            Text(failure, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                "O arquivo não foi alterado. Você ainda pode usar “Abrir em outro app” no topo.",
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
                        viewerPath = "/xlsx/viewer.html",
                        documentMimeType = XLSX_MIME,
                        bridge = DocumentBridge(
                            onProgressCallback = { stage = it },
                            onRenderedCallback = { rendered = true },
                            onPageCallback = { _, _ -> },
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
    }
}
