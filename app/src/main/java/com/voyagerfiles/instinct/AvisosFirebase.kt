package com.voyagerfiles.instinct

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject

/**
 * Pide el identificador de avisos de Firebase y se lo dice a la cola.
 *
 * Reglas que salieron de comparar con Clave, Recordatorios y Calendario:
 * - Se pide al volver a la pantalla principal, no al arrancar el proceso, y se reintenta cada
 *   vez que la app pasa al frente.
 * - El identificador se guarda en preferencias y se reenvia a la cola en cada vuelta, asi un
 *   fallo de red no lo pierde.
 * - Nada de red en el hilo principal: los avisos de Firebase contestan en el hilo principal y
 *   ahi una peticion de red lanza NetworkOnMainThreadException, que se perdia en silencio.
 * - Cada camino deja rastro en la cola, incluso el fallo al arrancar Firebase.
 */
object AvisosFirebase {

    private const val PREFS = "gestor_avisos"
    private const val TOKEN = "token_fcm"
    private const val ESPERA_MAXIMA_MS = 25_000L

    @Volatile
    private var pidiendo = false

    private fun prefs(contexto: Context) =
        contexto.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun tokenGuardado(contexto: Context): String =
        prefs(contexto).getString(TOKEN, "").orEmpty()

    private fun guardarToken(contexto: Context, token: String) {
        if (token.isBlank()) return
        prefs(contexto).edit().putString(TOKEN, token).apply()
        Log.i("Gestor", "Avisos: identificador guardado (" + token.length + " caracteres)")
    }

    /** Se llama al pasar al frente: reenvia el guardado y, si no hay, lo pide. */
    fun asegurar(contexto: Context) {
        val app = contexto.applicationContext
        val guardado = tokenGuardado(app)
        if (guardado.isNotBlank()) {
            // Ya se tenia de una sesion anterior: se manda a la cola aunque Firebase no
            // vuelva a contestar (un fallo de red no puede dejar la cola a ciegas).
            Cola.registrarAvisoEnSegundoPlano(guardado)
        }
        if (pidiendo) return
        pidiendo = true

        // Que el codigo si llego aqui, aunque despues Firebase se quede colgado.
        Cola.enviarReciboEnSegundoPlano(
            "aviso-intento",
            "aviso_intento",
            0,
            0L,
            JSONObject().put("paquete", app.packageName)
        )

        Thread {
            try {
                Thread.sleep(ESPERA_MAXIMA_MS)
            } catch (e: InterruptedException) {
                return@Thread
            }
            if (pidiendo) {
                Log.w("Gestor", "Avisos: Firebase no contesto en " + ESPERA_MAXIMA_MS / 1000 + " s")
                Cola.enviarRecibo(
                    "aviso-sin-respuesta",
                    "aviso_sin_respuesta",
                    0,
                    0L,
                    JSONObject().put("segundos", ESPERA_MAXIMA_MS / 1000)
                )
            }
        }.start()

        // Sin Firebase arrancado no hay nada que pedir: se dice y se sale, sin dependencias nuevas.
        if (FirebaseApp.getApps(app).isEmpty()) {
            pidiendo = false
            Log.i("Gestor", "Avisos: Firebase no arranco (sin aplicacion por defecto)")
            Cola.enviarRecibo(
                "aviso-sin-firebase",
                "aviso_sin_firebase",
                0,
                0L,
                JSONObject().put("paquete", app.packageName).put("motivo", "FirebaseApp.getApps vacio")
            )
            return
        }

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
                    guardarToken(app, aviso)
                    // En hilo de fondo: este listener corre en el principal.
                    Cola.registrarAvisoEnSegundoPlano(aviso)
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
        Cola.enviarReciboEnSegundoPlano(
            estado,
            estado.replace('-', '_'),
            0,
            0L,
            JSONObject()
                .put("mensaje", error.message ?: error.javaClass.simpleName)
                .put("causa", partes.toString())
                .put("paquete", contexto.packageName)
        )
    }
}
