package com.voyagerfiles.instinct

import android.os.Environment
import java.io.File
import java.io.IOException

/**
 * El perro guardian. Ningun borrado pasa de aqui sin cumplir estas reglas.
 * Devuelve null cuando la ruta se puede tocar, o el motivo del rechazo.
 */
object Guardian {
    // Solo se borra dentro de estas carpetas (relativas a la raiz del almacenamiento).
    private val permitidas = listOf(
        "Download",
        "DCIM/Screenshots",
        "DCIM/Screen recordings",
        "Pictures/Screenshots",
        "Movies/Screen recordings",
        "Gestor"
    )

    // Intocables siempre, aunque una orden lo pida.
    private val intocables = listOf(
        "Android/data",
        "Android/obb",
        "Android/media",
        "DCIM/Camera",
        "Documents",
        "WhatsApp"
    )

    private fun raiz(): String =
        Environment.getExternalStorageDirectory()?.absolutePath ?: ""

    fun motivoDeRechazo(ruta: String): String? {
        val raiz = raiz()
        if (raiz.isEmpty()) return "sin almacenamiento externo"
        val absoluta = try {
            File(ruta).canonicalPath
        } catch (e: IOException) {
            return "ruta no resoluble"
        }
        if (!absoluta.startsWith(raiz + "/")) return "fuera del almacenamiento del telefono"
        val relativa = absoluta.removePrefix(raiz + "/")
        for (intocable in intocables) {
            if (relativa == intocable || relativa.startsWith(intocable + "/")) {
                return "carpeta intocable (" + intocable + ")"
            }
        }
        for (permitida in permitidas) {
            if (relativa == permitida || relativa.startsWith(permitida + "/")) return null
        }
        return "fuera de las carpetas permitidas"
    }

    fun estaPermitida(ruta: String): Boolean = motivoDeRechazo(ruta) == null
}
