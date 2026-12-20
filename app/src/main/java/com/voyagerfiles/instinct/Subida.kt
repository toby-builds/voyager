package com.voyagerfiles.instinct

import android.content.Context
import com.voyagerfiles.data.local.AppDatabase
import com.voyagerfiles.data.repository.ConnectionRepository
import com.voyagerfiles.data.repository.FileItem
import com.voyagerfiles.data.repository.FileProvider
import com.voyagerfiles.data.repository.FileProviderFactory
import com.voyagerfiles.data.model.RemoteConnection
import com.voyagerfiles.security.AndroidCredentialCipher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Orden "subir": coge archivos del telefono y los deja en una carpeta de una conexion remota
 * (Koofr, que ya esta configurada como WebDAV).
 *
 * Reglas:
 * - No duplica: si en el destino ya hay un archivo con el mismo nombre y el mismo tamano, se
 *   salta y el recibo dice "ya estaba". Si el tamano no coincide, se sube y reemplaza.
 * - Reintenta: dos intentos por archivo. El que falla queda en el recibo con su motivo y la
 *   orden sigue con los demas.
 * - Va por partes: lee el archivo del telefono y lo escribe en el servidor sin cargarlo en
 *   memoria, asi entran los APK de 200 MB.
 */
object Subida {

    private const val INTENTOS = 2

    fun ejecutar(context: Context, orden: Orden): Operaciones.Resultado {
        val p = orden.parametros
        val nombreConexion = if (p.optString("conexion").isNotBlank()) p.optString("conexion") else "Koofr"
        val carpeta = p.optString("carpeta")
        val origenes = p.optJSONArray("origenes") ?: JSONArray()
        if (origenes.length() == 0) return fallo("faltan los origenes")

        val conexion = buscarConexion(context, nombreConexion)
            ?: return fallo("no hay una conexion llamada $nombreConexion en la app")

        val proveedor = FileProviderFactory.createRemote(context, conexion)
        val resultados = JSONArray()
        var subidos = 0
        var bytes = 0L
        var errores = 0

        val destino = runBlocking { prepararCarpeta(proveedor, conexion, carpeta) }
        if (destino == null) {
            return fallo("no se pudo preparar la carpeta $carpeta en $nombreConexion")
        }

        for (i in 0 until origenes.length()) {
            val ruta = origenes.optString(i)
            if (ruta.isBlank()) continue
            val archivo = File(ruta)
            if (!archivo.isFile) {
                errores++
                resultados.put(JSONObject().put("archivo", archivo.name).put("error", "no existe"))
                continue
            }
            val yaEstaba = runBlocking { existeIgual(proveedor, destino, archivo) }
            if (yaEstaba) {
                resultados.put(
                    JSONObject().put("archivo", archivo.name).put("bytes", archivo.length())
                        .put("resultado", "ya estaba")
                )
                continue
            }
            var ultimoError = ""
            var hecho = false
            for (intento in 1..INTENTOS) {
                val ok = runBlocking {
                    runCatching {
                        val entrada = archivo.inputStream()
                        entrada.use {
                            proveedor.writeStream(
                                path = unir(destino, archivo.name),
                                input = it,
                                sourcePath = archivo.absolutePath,
                                totalBytes = archivo.length(),
                            ).getOrThrow()
                        }
                        true
                    }.getOrElse { error ->
                        ultimoError = error.message ?: error.javaClass.simpleName
                        false
                    }
                }
                if (ok) {
                    hecho = true
                    break
                }
            }
            if (hecho) {
                subidos++
                bytes += archivo.length()
                resultados.put(
                    JSONObject().put("archivo", archivo.name).put("bytes", archivo.length())
                        .put("resultado", "subido")
                )
            } else {
                errores++
                resultados.put(
                    JSONObject().put("archivo", archivo.name)
                        .put("error", if (ultimoError.isBlank()) "no se pudo subir" else ultimoError)
                )
            }
        }

        val detalle = JSONObject()
            .put("conexion", nombreConexion)
            .put("destino", destino)
            .put("resultados", resultados)
            .put("errores", errores)
        val motivo = when {
            subidos > 0 -> "subido"
            errores > 0 -> "no se subio nada"
            else -> "ya estaba todo"
        }
        return Operaciones.Resultado(subidos > 0 || errores == 0, motivo, subidos, bytes, detalle)
    }

    private fun buscarConexion(context: Context, nombre: String): RemoteConnection? {
        val db = AppDatabase.getInstance(context)
        val repo = ConnectionRepository(db.connectionDao(), AndroidCredentialCipher())
        val lista = runBlocking { repo.connections.first() }
        return lista.firstOrNull { it.name.equals(nombre, ignoreCase = true) }
            ?: lista.firstOrNull { it.host.contains("koofr", ignoreCase = true) }
    }

    /** Devuelve la ruta remota de destino, creando las carpetas que falten. */
    private suspend fun prepararCarpeta(
        proveedor: FileProvider,
        conexion: RemoteConnection,
        carpeta: String,
    ): String? {
        var actual = conexion.remotePath.trimEnd('/').ifBlank { "/" }
        val partes = carpeta.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        for (parte in partes) {
            val hijos = proveedor.listFiles(actual).getOrElse { return null }
            val existe = hijos.firstOrNull { it.isDirectory && it.name.equals(parte, ignoreCase = true) }
            actual = if (existe != null) existe.path else {
                val creada = proveedor.createDirectory(actual, parte).getOrElse { return null }
                creada.path
            }
        }
        return actual
    }

    private suspend fun existeIgual(proveedor: FileProvider, carpeta: String, archivo: File): Boolean {
        val hijos: List<FileItem> = proveedor.listFiles(carpeta).getOrElse { return false }
        val remoto = hijos.firstOrNull { !it.isDirectory && it.name == archivo.name } ?: return false
        return remoto.size == archivo.length()
    }

    private fun unir(carpeta: String, nombre: String): String =
        carpeta.trimEnd('/') + "/" + nombre

    private fun fallo(motivo: String): Operaciones.Resultado =
        Operaciones.Resultado(false, motivo, 0, 0L, JSONObject().put("motivo", motivo))
}
