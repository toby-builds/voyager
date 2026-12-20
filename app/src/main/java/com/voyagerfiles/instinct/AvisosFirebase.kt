package com.voyagerfiles.instinct

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject

/**
 * Pide el identificador de avisos de Firebase y se lo dice a la cola.
 *
 * Se pide al volver a la pantalla principal (no al arrancar el proceso): asi se
 * reintenta cada vez que la app pasa al frente, que es como funciona la app de
 * Clave, la que si recibe avisos. Si el primer intento falla al arrancar en
 * frio, el siguiente lo vuelve a probar sin reinstalar nada.
 *
 * Cada camino manda un recibo a la cola, incluso el fallo al arrancar Firebase,
 * para que el motivo se pueda leer desde fuera sin mirar el telefono.
 */
object AvisosFirebase {

    @Volatile
    private var pidiendo = false

    fun asegurar(contexto: Context) {
        if (pidiendo) return
        pidiendo = true
        val app = contexto.applicationContext
        // Recibo antes de tocar Firebase: asi se sabe que el codigo si llego aqui, aunque
        // despues Firebase se quede colgado y no conteste ni bien ni mal.
        runCatching {
            Cola.enviarRecibo(
                "aviso-intento",
                "aviso_intento",
                0,
                0L,
                JSONObject().put("paquete", app.packageName)
            )
        }
        // Si en 25 segundos Firebase no ha contestado, se dice tambien: un cuelgue no puede
        // quedarse sin rastro.
        Thread {
            try {
                Thread.sleep(25_000)
            } catch (e: InterruptedException) {
                return@Thread
            }
            if (pidiendo) {
                runCatching {
                    Cola.enviarRecibo(
                        "aviso-sin-respuesta",
                        "aviso_sin_respuesta",
                        0,
                        0L,
                        JSONObject().put("segundos", 25)
                    )
                }
            }
        }.start()
        try {
            val opciones = FirebaseApp.getInstance().options
            Log.i(
                "Gestor",
                "Avisos: app=" + opciones.applicationId +
                    " remitente=" + opciones.gcmSenderId +
                    " proyecto=" + opciones.projectId +
                    " clave=" + (opciones.apiKey?.length ?: 0) + " caracteres" +
                    " paquete=" + app.packageName
            )
            val mensajeria = FirebaseMessaging.getInstance()
            Log.i("Gestor", "Avisos: pidiendo identificador a Firebase")
            mensajeria.token
                .addOnSuccessListener { aviso ->
                    Log.i("Gestor", "Avisos: Firebase entrego el identificador (largo=" + aviso.length + ")")
                    runCatching { Cola.registrarAviso(aviso) }
                }
                .addOnFailureListener { error ->
                    Log.i("Gestor", "Avisos: Firebase no entrego identificador: " + (error.message ?: error.javaClass.simpleName))
                    enviarFallo(app, "aviso-fallo", error)
                }
                .addOnCompleteListener { tarea ->
                    pidiendo = false
                    Log.i(
                        "Gestor",
                        "Avisos: tarea terminada, ok=" + tarea.isSuccessful +
                            " error=" + (tarea.exception?.message ?: "ninguno")
                    )
                }
        } catch (error: Throwable) {
            // Firebase ni siquiera arranco (configuracion o servicios de Google): antes esto
            // solo se apuntaba en el registro del telefono y desde fuera no se veia nada.
            pidiendo = false
            Log.i("Gestor", "Avisos: no se pudo usar Firebase: " + (error.message ?: error.javaClass.simpleName))
            enviarFallo(app, "aviso-sin-firebase", error)
        }
    }

    private fun enviarFallo(contexto: Context, estado: String, error: Throwable) {
        val partes = StringBuilder()
        var causa: Throwable? = error
        var vueltas = 0
        while (causa != null && vueltas < 6) {
            partes.append(causa.javaClass.name).append(": ")
                .append(causa.message ?: "sin mensaje").append(" | ")
            causa = causa.cause
            vueltas++
        }
        Log.i("Gestor", "Avisos: causa completa: " + partes)
        runCatching {
            Cola.enviarRecibo(
                estado,
                estado,
                0,
                0L,
                JSONObject()
                    .put("mensaje", error.message ?: error.javaClass.simpleName)
                    .put("causa", partes.toString())
                    .put("paquete", contexto.packageName)
            )
        }
    }
}
