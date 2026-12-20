package com.voyagerfiles.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voyagerfiles.R
import com.voyagerfiles.data.model.FileItem
import com.voyagerfiles.media.CompresorVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DecimalFormat

/**
 * Comprimir un video sin salir del gestor: se elige la calidad, se ve el peso de antes y el
 * estimado de despues, y mientras trabaja se ve el progreso y se puede cancelar.
 * Todo con lo que trae Android: no usa internet ni librerias externas.
 */
@Composable
fun ComprimirVideoDialog(
    archivo: FileItem,
    onCerrar: () -> Unit,
) {
    val origen = remember(archivo.path) { File(archivo.path) }
    val medidas = remember(archivo.path) { CompresorVideo.medir(origen) }
    val pesoAntes = remember(archivo.path) { origen.length() }
    var calidad by remember { mutableStateOf(1) }
    var trabajando by remember { mutableStateOf(false) }
    var progreso by remember { mutableStateOf(0) }
    var cancelado by remember { mutableStateOf(false) }
    var resultado by remember { mutableStateOf<String?>(null) }
    val alcance = rememberCoroutineScope()
    val textoListo = stringResource(R.string.comprimir_listo)
    val textoFallo = stringResource(R.string.comprimir_fallo)

    val opciones = listOf(
        Triple(stringResource(R.string.comprimir_calidad_alta), 1920, 5000),
        Triple(stringResource(R.string.comprimir_calidad_media), 1280, 2500),
        Triple(stringResource(R.string.comprimir_calidad_baja), 854, 1200),
    )
    val elegida = opciones[calidad]
    val estimado = remember(calidad, archivo.path) {
        val (anchoOriginal, altoOriginal, durMs) = medidas
        val escala = if (maxOf(anchoOriginal, altoOriginal) > 0) {
            minOf(1f, elegida.second.toFloat() / maxOf(anchoOriginal, altoOriginal))
        } else 1f
        val ancho = ((anchoOriginal * escala).toInt() / 2 * 2).coerceAtLeast(2)
        val alto = ((altoOriginal * escala).toInt() / 2 * 2).coerceAtLeast(2)
        val bits = CompresorVideo.bitrateObjetivo(
            entrada = origen,
            opciones = CompresorVideo.Opciones(ladoMaximo = elegida.second, bitrateKbps = elegida.third),
            ancho = ancho,
            alto = alto,
            duracionMs = durMs
        )
        val segundos = (durMs / 1000.0).coerceAtLeast(1.0)
        (bits / 8.0 * segundos).toLong()
    }

    AlertDialog(
        onDismissRequest = { if (!trabajando) onCerrar() },
        title = { Text(stringResource(R.string.comprimir_video)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = archivo.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(R.string.comprimir_antes) + ": " + peso(pesoAntes),
                    style = MaterialTheme.typography.bodySmall
                )
                opciones.forEachIndexed { indice, opcion ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = calidad == indice, enabled = !trabajando) {
                                calidad = indice
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = calidad == indice,
                            onClick = { if (!trabajando) calidad = indice },
                            enabled = !trabajando
                        )
                        Text(opcion.first, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(
                    text = stringResource(R.string.comprimir_despues) + ": ~" + peso(estimado),
                    style = MaterialTheme.typography.bodySmall
                )
                if (trabajando) {
                    LinearProgressIndicator(
                        progress = { progreso / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("$progreso%", style = MaterialTheme.typography.bodySmall)
                }
                resultado?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            if (trabajando) {
                TextButton(onClick = { cancelado = true }) {
                    Text(stringResource(R.string.comprimir_cancelar))
                }
            } else {
                TextButton(
                    enabled = resultado == null,
                    onClick = {
                        trabajando = true
                        cancelado = false
                        progreso = 0
                        alcance.launch {
                            val salida = File(
                                origen.parentFile,
                                origen.nameWithoutExtension + "-comprimido.mp4"
                            )
                            val r = withContext(Dispatchers.IO) {
                                CompresorVideo.comprimir(
                                    entrada = origen,
                                    salida = salida,
                                    opciones = CompresorVideo.Opciones(
                                        ladoMaximo = elegida.second,
                                        bitrateKbps = elegida.third
                                    ),
                                    progreso = { progreso = it },
                                    cancelado = { cancelado }
                                )
                            }
                            trabajando = false
                            resultado = if (r.isSuccess) {
                                textoListo + ": " + salida.name + " (" + peso(salida.length()) + ")"
                            } else {
                                val motivo = r.exceptionOrNull()?.message
                                if (motivo.isNullOrBlank()) textoFallo else textoFallo + ": " + motivo
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.comprimir_empezar))
                }
            }
        },
        dismissButton = {
            if (!trabajando) {
                TextButton(onClick = onCerrar) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}

private fun peso(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return DecimalFormat("0.0").format(mb) + " MB"
}
