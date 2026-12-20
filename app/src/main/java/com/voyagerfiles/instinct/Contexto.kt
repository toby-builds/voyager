package com.voyagerfiles.instinct

import android.content.Context

/**
 * Guarda el contexto de la app para las piezas que no lo reciben por parametro
 * (la cola de ordenes trabaja sin pantalla).
 */
object Contexto {
    @Volatile
    private var aplicacion: Context? = null

    fun iniciar(context: Context) {
        aplicacion = context.applicationContext
    }

    fun app(): Context? = aplicacion
}
