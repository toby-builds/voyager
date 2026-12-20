package com.voyagerfiles.instinct

import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Papelera interna del gestor: en vez de borrar, mueve a una carpeta con la fecha y la vacia
 * a los 7 dias. Confirmada por Toby: nada se borra directo.
 */
object Papelera {

    private const val NOMBRE = ".gestor-papelera"
    const val DIAS = 7

    fun carpetaDelDia(): File {
        val sello = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return File(File(Environment.getExternalStorageDirectory(), NOMBRE), sello)
    }

    fun mover(archivo: File): File? {
        val destino = File(carpetaDelDia(), archivo.name)
        return try {
            destino.parentFile?.mkdirs()
            var objetivo = destino
            var n = 1
            while (objetivo.exists() && n < 500) {
                objetivo = File(destino.parentFile, archivo.name + " (" + n + ")")
                n++
            }
            if (archivo.renameTo(objetivo)) objetivo else null
        } catch (e: Exception) {
            null
        }
    }

    fun fechaDePurga(): String {
        val sello = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cuando = Date(System.currentTimeMillis() + DIAS * 24L * 60L * 60L * 1000L)
        return sello.format(cuando)
    }

    fun vaciarViejas(): Int {
        val base = File(Environment.getExternalStorageDirectory(), NOMBRE)
        val hijos = base.listFiles() ?: return 0
        val limite = System.currentTimeMillis() - DIAS * 24L * 60L * 60L * 1000L
        var borradas = 0
        for (hijo in hijos) {
            if (hijo.isDirectory && hijo.lastModified() < limite) {
                if (hijo.deleteRecursively()) borradas++
            }
        }
        return borradas
    }
}
