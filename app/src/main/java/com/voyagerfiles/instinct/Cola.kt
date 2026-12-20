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
            // Antes se devolvia false sin decir nada y el fallo no se veia en ninguna parte.
            Log.w("Gestor", "Recibo no enviado (" + estado + "): " + (e.message ?: e.javaClass.simpleName))
            false
        }
    }

    /**
     * Lo mismo que enviarRecibo, pero en un hilo de fondo.
     *
     * Los avisos de Firebase llegan en el hilo principal: si desde ahi se hace la peticion de
     * red, Android lanza NetworkOnMainThreadException y el error se perdia en silencio.
     */
    fun enviarReciboEnSegundoPlano(
        id: String,
        estado: String,
        archivos: Int,
        bytes: Long,
        detalle: JSONObject
    ) {
        Thread {
            runCatching { enviarRecibo(id, estado, archivos, bytes, detalle) }
        }.start()
    }

    /** Lo mismo que registrarAviso, pero en un hilo de fondo. */
    fun registrarAvisoEnSegundoPlano(aviso: String) {
        if (aviso.isBlank()) return
        Thread {
            runCatching { registrarAviso(aviso) }
        }.start()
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
                Log.w("Gestor", "La cola contesto HTTP " + codigo + " en " + ruta + ": " + texto)
                throw IOException("HTTP " + codigo + ": " + texto)
            }
            // Una respuesta vacia no es un error: se devuelve un objeto vacio y sigue.
            if (texto.isBlank()) return JSONObject()
            return runCatching { JSONObject(texto) }.getOrElse {
                Log.w("Gestor", "La cola contesto algo que no es JSON en " + ruta + ": " + texto)
                JSONObject()
            }
        } finally {
            conexion.disconnect()
        }
    }
}
