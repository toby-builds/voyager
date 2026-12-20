package com.voyagerfiles.instinct

import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lo que hay en la papelera del gestor, agrupado por dia, y las acciones de la pantalla
 * Recientemente eliminados de Apple: recuperar y vaciar.
 */
object PapeleraDatos {

    data class Elemento(
        val nombre: String,
        val ruta: String,
        val dia: String,
        val bytes: Long,
        val diasParaPurga: Int,
        val esCarpeta: Boolean
    )

    fun base(): File = File(Environment.getExternalStorageDirectory(), ".gestor-papelera")

    fun listar(): List<Elemento> {
        val raiz = base()
        val dias = raiz.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        val salida = mutableListOf<Elemento>()
        for (carpetaDia in dias.sortedByDescending { it.name }) {
            val fecha = try {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(carpetaDia.name)?.time
            } catch (e: Exception) {
                null
            }
            val diasPasados = if (fecha == null) 0 else ((System.currentTimeMillis() - fecha) / 86_400_000L).toInt()
            for (hijo in carpetaDia.listFiles() ?: emptyArray()) {
                salida.add(
                    Elemento(
                        nombre = hijo.name,
                        ruta = hijo.absolutePath,
                        dia = carpetaDia.name,
                        bytes = if (hijo.isDirectory) tamano(hijo) else hijo.length(),
                        diasParaPurga = (Papelera.DIAS - diasPasados).coerceAtLeast(0),
                        esCarpeta = hijo.isDirectory
                    )
                )
            }
        }
        return salida
    }

    fun recuperar(ruta: String): Boolean {
        val origen = File(ruta)
        if (!origen.exists()) return false
        val destino = File(Environment.getExternalStorageDirectory(), origen.name)
        val objetivo = if (destino.exists()) {
            File(Environment.getExternalStorageDirectory(), origen.name + " (recuperado)")
        } else {
            destino
        }
        return try {
            origen.renameTo(objetivo)
        } catch (e: Exception) {
            false
        }
    }

    fun vaciarTodo(): Int {
        var borrados = 0
        for (elemento in listar()) {
            val archivo = File(elemento.ruta)
            val hecho = if (archivo.isDirectory) archivo.deleteRecursively() else archivo.delete()
            if (hecho) borrados++
        }
        // Las carpetas de dia que quedan vacias tambien se van.
        base().listFiles()?.forEach { dia ->
            if (dia.isDirectory && (dia.listFiles()?.isEmpty() != false)) dia.delete()
        }
        return borrados
    }

    private fun tamano(carpeta: File): Long {
        var total = 0L
        carpeta.listFiles()?.forEach { hijo ->
            total += if (hijo.isDirectory) tamano(hijo) else hijo.length()
        }
        return total
    }
}
