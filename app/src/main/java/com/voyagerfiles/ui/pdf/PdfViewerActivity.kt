package com.voyagerfiles.ui.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

/**
 * Lector de PDF del propio gestor.
 *
 * Usa el mismo motor que las miniaturas (PdfRenderer): dibuja cada pagina como imagen y las
 * pone una debajo de otra. Se abre desde la lista cuando el archivo es un PDF del telefono,
 * para no mandar a Toby al "Abrir con" de Android.
 */
class PdfViewerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ruta = intent.getStringExtra(EXTRA_RUTA)
        val nombre = intent.getStringExtra(EXTRA_NOMBRE) ?: "PDF"
        if (ruta.isNullOrBlank()) {
            finish()
            return
        }
        setContent {
            MaterialTheme {
                LectorPdf(ruta = ruta, nombre = nombre, onCerrar = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_RUTA = "ruta"
        const val EXTRA_NOMBRE = "nombre"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LectorPdf(ruta: String, nombre: String, onCerrar: () -> Unit) {
    val contexto = LocalContext.current
    var escala by remember { mutableFloatStateOf(1f) }
    val paginas by produceState(initialValue = -1, ruta) {
        value = runCatching {
            abrirDocumento(contexto, ruta)?.use { it.pageCount } ?: -1
        }.getOrDefault(-1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(nombre, maxLines = 1) },
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onCerrar) {
                        Text("Volver")
                    }
                },
            )
        },
    ) { relleno ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(relleno)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        escala = (escala * zoom).coerceIn(0.5f, 4f)
                    }
                },
        ) {
            when {
                paginas < 0 -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                paginas == 0 -> Text("Este PDF no tiene paginas", Modifier.align(Alignment.Center))
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items((0 until paginas).toList()) { indice ->
                        PaginaPdf(contexto, ruta, indice, escala)
                    }
                }
            }
        }
    }
}

@Composable
private fun PaginaPdf(contexto: android.content.Context, ruta: String, indice: Int, escala: Float) {
    val imagen by produceState<Bitmap?>(initialValue = null, ruta, indice) {
        value = runCatching {
            abrirDocumento(contexto, ruta)?.use { documento ->
                documento.openPage(indice).use { pagina ->
                    val ancho = (pagina.width * 2).coerceAtLeast(1)
                    val alto = (pagina.height * 2).coerceAtLeast(1)
                    val mapa = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888)
                    mapa.eraseColor(Color.WHITE)
                    pagina.render(mapa, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    mapa
                }
            }
        }.getOrNull()
    }
    Column(Modifier.fillMaxWidth()) {
        val mapa = imagen
        if (mapa == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            Image(
                bitmap = mapa.asImageBitmap(),
                contentDescription = "Pagina " + (indice + 1),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer(scaleX = escala, scaleY = escala),
            )
        }
        Text(
            "Pagina " + (indice + 1),
            Modifier.padding(4.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

private fun abrirDocumento(contexto: android.content.Context, ruta: String): PdfRenderer? {
    val descriptor: ParcelFileDescriptor = if (ruta.startsWith("content://")) {
        contexto.contentResolver.openFileDescriptor(Uri.parse(ruta), "r") ?: return null
    } else {
        ParcelFileDescriptor.open(File(ruta), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    return PdfRenderer(descriptor)
}
