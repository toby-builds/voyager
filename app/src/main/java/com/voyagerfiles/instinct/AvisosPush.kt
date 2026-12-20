package com.voyagerfiles.instinct

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Avisos de Firebase: el "perro guardian" de Google que despierta la app.
 *
 * - Cuando Google entrega un aviso, la app se despierta y hace el trabajo de la cola en el acto,
 *   sin esperar la revision de cada 15 minutos.
 * - El aviso no lleva datos del usuario: solo dice "hay trabajo". Lo que hay que hacer se lee
 *   de la cola, que es la que manda.
 */
class AvisosPush : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        // El identificador cambia cada tanto: se lo decimos a la cola para que sepa a quien avisar.
        runCatching { Cola.registrarAviso(token) }
    }

    override fun onMessageReceived(mensaje: RemoteMessage) {
        // El aviso llega en un hilo de Firebase: el trabajo va en su propio hilo y sin ruido.
        Log.i("Gestor", "Aviso recibido: despertando la cola")
        Thread {
            runCatching { Trabajo.ejecutar(applicationContext) }
        }.start()
    }
}
