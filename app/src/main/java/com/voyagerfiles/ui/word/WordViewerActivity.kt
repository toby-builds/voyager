package com.voyagerfiles.ui.word

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Lector de Word del propio gestor.
 *
 * Un .docx es un ZIP con el texto en word/document.xml, asi que se lee sin ninguna libreria
 * externa: se sacan los parrafos y se muestran tal cual, con el texto seleccionable para
 * copiar. El .doc antiguo (binario) no se puede leer asi; en ese caso se avisa claro en vez
 * de abrir una pantalla vacia.
 */
class WordViewerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ruta = intent.getStringExtra(EXTRA_RUTA)
        val nombre = intent.getStringExtra(EXTRA_NOMBRE) ?: "Documento"
        if (ruta.isNullOrBlank()) {
            finish()
            return
        }
        setContent {
            MaterialTheme {
                LectorWord(ruta = ruta, nombre = nombre, onCerrar = { finish() })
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
private fun LectorWord(ruta: String, nombre: String, onCerrar: () -> Unit) {
    val contexto = LocalContext.current
    val estado by produceState<EstadoWord>(initialValue = EstadoWord.Cargando, ruta) {
        value = runCatching {
            val entrada = abrir(ruta, contexto)
                ?: return@runCatching EstadoWord.Error("No se pudo abrir el archivo")
            entrada.use { leerWord(it) }
        }.getOrElse { EstadoWord.Error(it.message ?: "No se pudo leer el documento") }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(nombre, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onCerrar) { Text("Volver") }
                },
            )
        },
    ) { relleno ->
        Box(Modifier.fillMaxSize().padding(relleno)) {
            when (val actual = estado) {
                EstadoWord.Cargando -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is EstadoWord.Error -> Text(
                    actual.mensaje,
                    Modifier.padding(24.dp).align(Alignment.Center),
                    style = MaterialTheme.typography.bodyLarge,
                )
                is EstadoWord.Texto -> {
                    if (actual.parrafos.isEmpty()) {
                        Text(
                            "El documento no tiene texto que mostrar",
                            Modifier.padding(24.dp).align(Alignment.Center),
                        )
                    } else {
                        SelectionContainer {
                            LazyColumn(
                                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(actual.parrafos) { parrafo ->
                                    Text(
                                        parrafo,
                                        Modifier.fillMaxWidth(),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal sealed interface EstadoWord {
    data object Cargando : EstadoWord
    data class Texto(val parrafos: List<String>) : EstadoWord
    data class Error(val mensaje: String) : EstadoWord
}

private fun abrir(ruta: String, contexto: android.content.Context): InputStream? = if (ruta.startsWith("content://")) {
    contexto.contentResolver.openInputStream(Uri.parse(ruta))
} else {
    val archivo = File(ruta)
    if (archivo.exists()) archivo.inputStream() else null
}

/** Devuelve los parrafos del documento, o un aviso claro si el formato no se puede leer. */
internal fun leerWord(entrada: InputStream): EstadoWord {
    val xml = runCatching { extraerDocumentoXml(entrada) }.getOrNull()
        ?: return EstadoWord.Error("Este Word no se pudo leer. Si es un .doc antiguo, no se puede abrir aqui.")
    val parrafos = parrafosDe(xml)
    return EstadoWord.Texto(parrafos)
}

private fun extraerDocumentoXml(entrada: InputStream): String? {
    ZipInputStream(entrada).use { zip ->
        var elemento = zip.nextEntry
        while (elemento != null) {
            if (elemento.name == "word/document.xml") {
                return zip.readBytes().toString(Charsets.UTF_8)
            }
            elemento = zip.nextEntry
        }
    }
    return null
}

/** Saca el texto de cada <w:p> del XML del documento. */
internal fun parrafosDe(xml: String): List<String> {
    val parrafos = mutableListOf<String>()
    for (bloque in xml.split("</w:p>")) {
        val texto = StringBuilder()
        var i = 0
        while (i < bloque.length) {
            val inicio = bloque.indexOf("<w:t", i)
            if (inicio < 0) break
            val cierreEtiqueta = bloque.indexOf('>', inicio)
            if (cierreEtiqueta < 0) break
            val fin = bloque.indexOf("</w:t>", cierreEtiqueta)
            if (fin < 0) break
            texto.append(decodificar(bloque.substring(cierreEtiqueta + 1, fin)))
            i = fin + 6
        }
        val limpio = texto.toString().trim()
        if (limpio.isNotEmpty()) parrafos.add(limpio)
    }
    return parrafos
}

private fun decodificar(texto: String): String = texto
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&apos;", "'")
    .replace("&amp;", "&")
