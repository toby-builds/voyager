package com.voyagerfiles.instinct

import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Borrado real sobre el almacenamiento compartido, a orden de la cola.
 *
 * Candados que se quedan siempre:
 * - La orden tiene que venir con confirmado=true, o no se toca nada.
 * - Solo se borran archivos, nunca carpetas.
 * - Nada fuera del almacenamiento compartido.
 * - Nunca dentro de las carpetas intocables (datos de otras apps, WhatsApp, etc.).
 * - El recibo dice exactamente que se borro, archivo por archivo.
 */
object Borrado {

    private const val MAXIMO_ARCHIVOS = 5000
    private const val MAXIMO_EN_RECIBO = 300

    data class Resultado(
        val archivos: Int,
        val bytes: Long,
        val borrados: List<String>,
        val errores: List<String>,
        val recortado: Boolean
    )

    private fun raizCompartida(): File = Environment.getExternalStorageDirectory()

    fun ejecutar(reglas: List<Regla>, usarPapelera: Boolean): Resultado {
        val raiz = raizCompartida().canonicalFile
        val raizRuta = raiz.absolutePath
        val intocables = GuardianConfig.carpetasIntocablesSiempre.map { normalizar(it) }
        // Ya no hay carpeta propia de papelera: se usa la de Voyager, asi que no se excluye ninguna.
        val papelera = ""


        val candidatos = LinkedHashSet<File>()
        for (regla in reglas) {
            val base = if (regla.ruta.isNullOrBlank()) raiz else File(regla.ruta)
            if (!base.exists()) continue
            val desde = fechaDe(regla.desde)
            recorrer(base, regla.que, desde, raizRuta, intocables, papelera, candidatos)
        }

        var borrados = 0
        var bytes = 0L
        val detalle = mutableListOf<String>()
        val errores = mutableListOf<String>()
        for (archivo in candidatos) {
            if (borrados >= MAXIMO_ARCHIVOS) break
            if (!archivo.isFile) continue
            val canonico = try {
                archivo.canonicalFile
            } catch (e: Exception) {
                continue
            }
            if (!canonico.absolutePath.startsWith(raizRuta + File.separator)) continue
            if (intocables.any { canonico.absolutePath.startsWith(it + File.separator) }) continue
            val tamano = canonico.length()
            val hecho = if (usarPapelera) Papelera.mover(canonico) else canonico.delete()
            if (hecho) {
                borrados++
                bytes += tamano
                if (detalle.size < MAXIMO_EN_RECIBO) detalle.add(canonico.absolutePath)
            } else if (errores.size < 50) {
                errores.add(canonico.absolutePath)
            }
        }
        return Resultado(borrados, bytes, detalle, errores, candidatos.size > MAXIMO_ARCHIVOS)
    }

    private fun recorrer(
        base: File,
        que: String,
        desde: Long?,
        raizRuta: String,
        intocables: List<String>,
        papelera: String,
        salida: MutableSet<File>,
        profundidad: Int = 0
    ) {
        if (profundidad > 12) return
        if (que == "archivo" || que == "ruta") {
            if (base.isFile && coincide(base, que, desde)) salida.add(base)
            return
        }
        val hijos = base.listFiles() ?: return
        for (hijo in hijos) {
            val ruta = try {
                hijo.canonicalFile.absolutePath
            } catch (e: Exception) {
                continue
            }
            if (!ruta.startsWith(raizRuta)) continue
            if (ruta == papelera || ruta.startsWith(papelera + File.separator)) continue
            if (intocables.any { ruta == it || ruta.startsWith(it + File.separator) }) continue
            if (hijo.isDirectory) {
                recorrer(hijo, que, desde, raizRuta, intocables, papelera, salida, profundidad + 1)
            } else if (coincide(hijo, que, desde)) {
                salida.add(hijo)
            }
        }
    }

    private fun coincide(archivo: File, que: String, desde: Long?): Boolean {
        if (desde != null && archivo.lastModified() < desde) return false
        val nombre = archivo.name.lowercase(Locale.ROOT)
        val ruta = archivo.absolutePath.lowercase(Locale.ROOT)
        return when (que) {
            "apk" -> nombre.endsWith(".apk")
            "capturas" -> ruta.contains("/screenshots/") || nombre.startsWith("screenshot") ||
                nombre.startsWith("captura")
            "grabaciones" -> ruta.contains("/screen recordings/") ||
                nombre.startsWith("screenrecorder") || nombre.startsWith("screen recording") ||
                nombre.startsWith("grabacion de pantalla") || nombre.startsWith("screen_recording")
            "archivo", "ruta", "todos", "" -> true
            else -> false
        }
    }

    private fun fechaDe(desde: String?): Long? {
        if (desde.isNullOrBlank()) return null
        return try {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(desde)?.time
        } catch (e: Exception) {
            null
        }
    }

    private fun normalizar(ruta: String): String = try {
        File(ruta).canonicalFile.absolutePath
    } catch (e: Exception) {
        ruta
    }
}
