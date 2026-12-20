package com.voyagerfiles.instinct

import android.content.Context
import com.voyagerfiles.data.local.AppDatabase
import com.voyagerfiles.data.model.ConnectionProtocol
import com.voyagerfiles.data.model.RemoteConnection
import com.voyagerfiles.data.repository.ConnectionRepository
import com.voyagerfiles.security.AndroidCredentialCipher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Deja Koofr puesto como ubicacion, una sola vez.
 *
 * Koofr no esta en la lista de servicios del gestor, pero habla WebDAV:
 *   servidor app.koofr.net, puerto 443, TLS, ruta /dav/Koofr
 * El usuario es el correo de la cuenta y la contrasena es una "contrasena de aplicacion"
 * que se genera en Koofr (Ajustes -> Contrasenas de aplicacion). Esa contrasena NO va en el
 * codigo: la conexion se siembra vacia y se escribe una vez desde el formulario del gestor.
 */
object Koofr {

    const val NOMBRE = "Koofr"
    const val SERVIDOR = "app.koofr.net"
    const val PUERTO = 443
    const val RUTA = "/dav/Koofr"
    const val USUARIO = "poach_emptiness574@aleeas.com"

    private const val PREFS = "instinct_gestor"
    private const val LLAVE = "koofr_sembrado"

    fun sembrar(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(LLAVE, false)) return
        val db = AppDatabase.getInstance(context)
        val repo = ConnectionRepository(db.connectionDao(), AndroidCredentialCipher())
        // Si ya hay una conexion con ese servidor, no se duplica.
        val conexiones: List<RemoteConnection> = runBlocking {
            db.connectionDao().getAllConnections().first()
        }
        val ya = conexiones.any { it.host.equals(SERVIDOR, ignoreCase = true) }
        if (!ya) {
            runBlocking {
                repo.save(
                    RemoteConnection(
                        name = NOMBRE,
                        protocol = ConnectionProtocol.WEBDAV,
                        host = SERVIDOR,
                        port = PUERTO,
                        useTls = true,
                        username = USUARIO,
                        password = "",
                        remotePath = RUTA
                    )
                )
            }
        }
        android.util.Log.i("Gestor", "Koofr sembrado: ya_existia=$ya servidor=$SERVIDOR")
        prefs.edit().putBoolean(LLAVE, true).apply()
    }
}
