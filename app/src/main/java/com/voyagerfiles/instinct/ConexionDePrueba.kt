package com.voyagerfiles.instinct

import android.content.Context
import android.util.Log
import com.voyagerfiles.data.local.AppDatabase
import com.voyagerfiles.data.model.ConnectionProtocol
import com.voyagerfiles.data.model.RemoteConnection
import com.voyagerfiles.data.repository.ConnectionRepository
import com.voyagerfiles.security.AndroidCredentialCipher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File

/**
 * Conexion de prueba para el emulador.
 *
 * Si existe el archivo /storage/emulated/0/InstintoPruebaConexion.json, se crea una conexion
 * WebDAV con esos datos. Sirve para probar la orden "subir" contra un servidor levantado en la
 * propia maquina de pruebas, sin tocar la conexion real de Koofr. En un telefono normal el
 * archivo no existe y esto no hace nada.
 */
object ConexionDePrueba {

    private const val ARCHIVO = "/storage/emulated/0/InstintoPruebaConexion.json"

    fun sembrar(context: Context) {
        val archivo = File(ARCHIVO)
        if (!archivo.isFile) return
        runCatching {
            val datos = JSONObject(archivo.readText())
            val nombre = datos.optString("nombre", "Prueba")
            val db = AppDatabase.getInstance(context)
            val repo = ConnectionRepository(db.connectionDao(), AndroidCredentialCipher())
            val conexiones: List<RemoteConnection> = runBlocking {
                db.connectionDao().getAllConnections().first()
            }
            if (conexiones.any { it.name.equals(nombre, ignoreCase = true) }) {
                Log.i("Gestor", "Conexion de prueba: ya estaba $nombre")
                return@runCatching
            }
            runBlocking {
                repo.save(
                    RemoteConnection(
                        name = nombre,
                        protocol = ConnectionProtocol.WEBDAV,
                        host = datos.getString("host"),
                        port = datos.optInt("puerto", 8080),
                        useTls = datos.optBoolean("tls", false),
                        username = datos.optString("usuario", ""),
                        password = datos.optString("clave", ""),
                        remotePath = datos.optString("ruta", "/")
                    )
                )
            }
            Log.i("Gestor", "Conexion de prueba sembrada: $nombre")
        }.onFailure { error ->
            Log.i("Gestor", "Conexion de prueba: fallo: " + (error.message ?: error.javaClass.simpleName))
        }
    }
}
