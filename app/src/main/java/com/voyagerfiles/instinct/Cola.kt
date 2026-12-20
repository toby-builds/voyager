package com.voyagerfiles.instinct

import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Cola {
    private const val ESPERA_CONEXION_MS = 15000
    private const val ESPERA_LECTURA_MS = 20000

    fun obtenerOrdenes(): List<Orden> {
        val respuesta = peticion("/ordenes", "GET", null)
        val arreglo = respuesta.optJSONArray("ordenes") ?: return emptyList()
        val ordenes = mutableListOf<Orden>()
        for (i in 0 until arreglo.length()) {
            ordenes.add(Orden.desdeJson(arreglo.getJSONObject(i)))
        }
        return ordenes
    }

    fun enviarRecibo(
        id: String,
        estado: String,
        archivos: Int,
        bytes: Long,
        detalle: JSONObject
    ): Boolean {
        val cuerpo = JSONObject().apply {
            put("id", id)
            put("estado", estado)
            put("archivos", archivos)
            put("bytes", bytes)
            put("detalle", detalle)
            put("dispositivo", Claves.DISPOSITIVO)
        }
        return try {
            peticion("/recibo", "POST", cuerpo.toString())
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Le dice a la cola cual es el identificador de avisos de este telefono. */
    fun registrarAviso(aviso: String): Boolean {
        if (aviso.isBlank()) return false
        val cuerpo = JSONObject().apply {
            put("dispositivo", Claves.DISPOSITIVO)
            put("aviso", aviso)
        }
        return try {
            peticion("/registro", "POST", cuerpo.toString())
            // Se deja en el registro para poder probar en el emulador que el telefono
            // quedo apuntado en la cola y que la cola sabe a donde avisarle.
            Log.i("Gestor", "Aviso registrado: enviado=true largo=" + aviso.length)
            true
        } catch (e: Exception) {
            Log.i("Gestor", "Aviso registrado: enviado=false motivo=" + (e.message ?: ""))
            false
        }
    }

    private fun peticion(ruta: String, metodo: String, cuerpo: String?): JSONObject {
        val conexion = (URL(Claves.URL_BASE + ruta).openConnection() as HttpURLConnection).apply {
            requestMethod = metodo
            connectTimeout = ESPERA_CONEXION_MS
            readTimeout = ESPERA_LECTURA_MS
            setRequestProperty("x-clave", Claves.CLAVE_APARATO)
            // Con esto la cola sabe de que aparato viene la consulta y le entrega solo lo suyo.
            setRequestProperty("x-dispositivo", Claves.DISPOSITIVO)
            setRequestProperty("accept", "application/json")
            if (cuerpo != null) {
                doOutput = true
                setRequestProperty("content-type", "application/json; charset=utf-8")
            }
        }
        try {
            if (cuerpo != null) {
                conexion.outputStream.use { it.write(cuerpo.toByteArray(Charsets.UTF_8)) }
            }
            val codigo = conexion.responseCode
            val flujo = if (codigo in 200..299) conexion.inputStream else conexion.errorStream
            val texto = flujo?.bufferedReader()?.use { it.readText() } ?: ""
            if (codigo !in 200..299) {
                throw IOException("HTTP " + codigo + ": " + texto)
            }
            return JSONObject(texto)
        } finally {
            conexion.disconnect()
        }
    }
}
