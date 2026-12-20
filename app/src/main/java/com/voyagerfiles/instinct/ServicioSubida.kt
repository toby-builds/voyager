package com.voyagerfiles.instinct

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Sube archivos del telefono al servidor en un servicio en primer plano.
 *
 * Va aparte del trabajo normal porque una subida de varios cientos de megas no cabe en el rato
 * que el sistema le da a un trabajo en segundo plano: si se corta a los diez minutos, el archivo
 * queda a medias. Con el servicio en primer plano la subida sigue aunque la app no este en
 * pantalla, y la notificacion dice que esta pasando.
 */
class ServicioSubida : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val crudo = intent?.getStringExtra(EXTRA_ORDEN)
        if (crudo.isNullOrBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val orden = try {
            Orden.desdeJson(JSONObject(crudo))
        } catch (e: Exception) {
            Log.i("Gestor", "Subida: orden ilegible: " + (e.message ?: ""))
            stopSelf()
            return START_NOT_STICKY
        }
        anunciar()
        Thread {
            try {
                val resultado = Subida.ejecutar(applicationContext, orden)
                val detalle = JSONObject().apply {
                    put("tipo", orden.tipo)
                    put("confirmada", orden.confirmado)
                    put("motivo", resultado.motivo)
                    put("bytes", resultado.bytes)
                    put("detalle", resultado.detalle)
                }
                Cola.enviarRecibo(
                    orden.id,
                    if (resultado.ok) "hecha" else "rechazada",
                    resultado.archivos,
                    resultado.bytes,
                    detalle,
                )
                Log.i("Gestor", "Recibo subida: id=" + orden.id + " ok=" + resultado.ok + " archivos=" + resultado.archivos)
            } catch (t: Throwable) {
                Log.i("Gestor", "Subida: fallo: " + (t.message ?: t.javaClass.simpleName))
                try {
                    Cola.enviarRecibo(
                        orden.id, "rechazada", 0, 0L,
                        JSONObject().put("tipo", orden.tipo)
                            .put("motivo", "fallo la subida: " + (t.message ?: t.javaClass.simpleName))
                    )
                } catch (ignorado: Exception) {
                    // Si tampoco se puede avisar, la orden vence sola en la cola.
                }
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
        return START_NOT_STICKY
    }

    private fun anunciar() {
        val gestor = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = NotificationChannel(
                CANAL, "Subidas a Koofr", NotificationManager.IMPORTANCE_LOW
            )
            canal.description = "Avisa mientras se suben archivos al servidor"
            gestor.createNotificationChannel(canal)
        }
        val aviso: Notification = NotificationCompat.Builder(this, CANAL)
            .setContentTitle("Subiendo archivos")
            .setContentText("Instinct esta subiendo tus archivos a Koofr")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID_AVISO, aviso, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID_AVISO, aviso)
        }
    }

    companion object {
        private const val EXTRA_ORDEN = "orden"
        private const val CANAL = "instinto_subida"
        private const val ID_AVISO = 4711

        /** Lanza la subida en primer plano. Devuelve false si el sistema no la dejo arrancar. */
        fun iniciar(context: Context, orden: Orden): Boolean {
            val intent = Intent(context, ServicioSubida::class.java)
                .putExtra(EXTRA_ORDEN, orden.aJson().toString())
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (t: Throwable) {
                Log.i("Gestor", "Subida: no arranco el servicio: " + (t.message ?: ""))
                false
            }
        }
    }
}
