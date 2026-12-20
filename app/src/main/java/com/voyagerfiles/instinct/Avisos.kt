package com.voyagerfiles.instinct

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat

object Avisos {
    private const val CANAL = "instinct_avisos"
    private const val ID_NOTIFICACION = 7801

    fun mostrar(context: Context, titulo: String, texto: String, abrirPermiso: Boolean = false) {
        val gestor = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = NotificationChannel(CANAL, "Instinct", NotificationManager.IMPORTANCE_DEFAULT)
            gestor.createNotificationChannel(canal)
        }
        val pendiente = if (abrirPermiso && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intencion = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            intencion.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(
                context, 0, intencion,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        } else {
            null
        }
        val constructor = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setAutoCancel(true)
        if (pendiente != null) constructor.setContentIntent(pendiente)
        try {
            gestor.notify(ID_NOTIFICACION, constructor.build())
        } catch (e: SecurityException) {
            // Sin permiso de notificaciones: el recibo igual queda en el servidor.
        }
    }
}
