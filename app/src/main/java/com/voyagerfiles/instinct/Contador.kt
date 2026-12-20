package com.voyagerfiles.instinct

import android.os.Environment
import java.io.File
import java.util.Calendar

data class CarpetaConteo(val ruta: String, val archivos: Int, val bytes: Long)

data class Conteo(
    val archivos: Int,
    val bytes: Long,
    val carpetas: List<CarpetaConteo>,
    val permitidos: Int,
    val permitidosBytes: Long
)

object Contador {
    private const val PROFUNDIDAD_MAXIMA = 6

    fun inicioDeHoy(): Long {
        val calendario = Calendar.getInstance()
        calendario.set(Calendar.HOUR_OF_DAY, 0)
        calendario.set(Calendar.MINUTE, 0)
        calendario.set(Calendar.SECOND, 0)
        calendario.set(Calendar.MILLISECOND, 0)
        return calendario.timeInMillis
    }

    fun contarApksDeHoy(): Conteo {
        val raiz = Environment.getExternalStorageDirectory() ?: return Conteo(0, 0L, emptyList(), 0, 0L)
        val desde = inicioDeHoy()
        var archivos = 0
        var bytes = 0L
        var permitidos = 0
        var permitidosBytes = 0L
        val porCarpeta = LinkedHashMap<String, Pair<Int, Long>>()

        fun recorrer(carpeta: File, profundidad: Int) {
            if (profundidad > PROFUNDIDAD_MAXIMA) return
            val hijos = carpeta.listFiles() ?: return
            for (hijo in hijos) {
                if (hijo.isDirectory) {
                    if (hijo.name == "Android") continue
                    recorrer(hijo, profundidad + 1)
                    continue
                }
                if (!hijo.name.endsWith(".apk", ignoreCase = true)) continue
                if (hijo.lastModified() < desde) continue
                archivos++
                val tamano = hijo.length()
                bytes += tamano
                val rutaCarpeta = hijo.parentFile?.absolutePath ?: carpeta.absolutePath
                val anterior = porCarpeta[rutaCarpeta] ?: (0 to 0L)
                porCarpeta[rutaCarpeta] = (anterior.first + 1) to (anterior.second + tamano)
                if (Guardian.estaPermitida(hijo.absolutePath)) {
                    permitidos++
                    permitidosBytes += tamano
                }
            }
        }

        recorrer(raiz, 0)

        val carpetas = porCarpeta.map { (ruta, valores) ->
            CarpetaConteo(ruta, valores.first, valores.second)
        }.sortedByDescending { it.bytes }

        return Conteo(archivos, bytes, carpetas, permitidos, permitidosBytes)
    }

    fun formatearBytes(bytes: Long): String {
        if (bytes < 1024) return bytes.toString() + " B"
        val unidades = listOf("KB", "MB", "GB", "TB")
        var valor = bytes.toDouble() / 1024.0
        var indice = 0
        while (valor >= 1024.0 && indice < unidades.size - 1) {
            valor /= 1024.0
            indice++
        }
        return String.format("%.1f", valor) + " " + unidades[indice]
    }
}
