package com.voyagerfiles.instinct

import android.os.Environment
import com.voyagerfiles.data.repository.LocalTrashManager
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Papelera de la cola: usa la MISMA papelera de Voyager, para que lo que borra Instinct
 * aparezca en la pantalla de papelera del gestor y se pueda recuperar.
 * Se llama directo, sin depender de ningun ajuste de la app.
 */
object Papelera {

    const val DIAS = 7

    private fun gestor(): LocalTrashManager =
        LocalTrashManager(listOf(Environment.getExternalStorageDirectory()))

    /** Mueve a la papelera. Devuelve true si quedo guardado y recuperable. */
    fun mover(archivo: File): Boolean = runBlocking {
        gestor().moveToTrash(archivo.absolutePath).isSuccess
    }

    /** Borra lo que ya cumplio los 7 dias. Devuelve cuantos se fueron. */
    fun vaciarViejas(): Int = runBlocking {
        gestor().purgeOlderThan(DIAS).getOrDefault(0)
    }

    fun fechaDePurga(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        .format(java.util.Date(System.currentTimeMillis() + DIAS * 24L * 60L * 60L * 1000L))
}
