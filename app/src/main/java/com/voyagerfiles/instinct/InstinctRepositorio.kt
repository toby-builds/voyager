package com.voyagerfiles.instinct

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class OrdenInstinct(
    val id: String,
    val regla: String,
    val estado: String,
    val caducaEn: String?,
    val motivo: String?
)

data class ReciboInstinct(
    val ordenId: String,
    val hora: String,
    val archivos: Int,
    val bytesLiberados: Long,
    val saltados: Int,
    val fallidos: Int,
    val detalle: String?
)

data class EstadoInstinctUi(
    val ordenes: List<OrdenInstinct> = emptyList(),
    val recibos: List<ReciboInstinct> = emptyList(),
    val origen: String = "sin_consultar",
    val error: String? = null
)

object InstinctRepositorio {

    private const val WORKER_BASE = "https://archivos-cola.cesarronier.workers.dev"
    private const val CACHE_PREFS = "gestor_instinct_cache"
    private const val KEY_ORDENES_JSON = "ordenes_json"
    private const val KEY_RECIBOS_JSON = "recibos_json"

    suspend fun cargarEstado(context: Context, forzarRed: Boolean): EstadoInstinctUi =
        withContext(Dispatchers.IO) {
            val cache = leerCache(context)
            if (!forzarRed && cache.ordenes.isNotEmpty() || !forzarRed && cache.recibos.isNotEmpty()) {
                return@withContext cache.copy(origen = "caché local")
            }

            val claveDispositivo = obtenerClaveDispositivo()
            if (claveDispositivo.isNullOrBlank()) {
                return@withContext cache.copy(
                    origen = "sin clave de aparato",
                    error = "COLA_DEVICE_KEY no configurada en compilación"
                )
            }

            val ordenesRes = peticionGet("$WORKER_BASE/ordenes", claveDispositivo)
            val recibosRes = peticionGet("$WORKER_BASE/recibos", claveDispositivo)

            val ordenesParseadas = ordenesRes.body?.let(::parsearOrdenes)
            val recibosParseados = recibosRes.body?.let(::parsearRecibos)

            if (ordenesParseadas != null) {
                guardarCacheOrdenes(context, ordenesRes.body!!)
            }
            if (recibosParseados != null) {
                guardarCacheRecibos(context, recibosRes.body!!)
            }

            val errores = listOfNotNull(ordenesRes.error, recibosRes.error)
            EstadoInstinctUi(
                ordenes = ordenesParseadas ?: cache.ordenes,
                recibos = recibosParseados ?: cache.recibos,
                origen = if (errores.isEmpty()) "red (archivos-cola)" else "caché parcial",
                error = errores.joinToString(" | ").ifBlank { null }
            )
        }

    fun guardarReciboLocal(context: Context, recibo: ReciboInstinct) {
        val actual = leerCache(context).recibos.toMutableList()
        actual.removeAll { it.ordenId == recibo.ordenId && it.hora == recibo.hora }
        actual.add(0, recibo)
        val arr = JSONArray()
        actual.take(100).forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("orden_id", r.ordenId)
                    put("hora", r.hora)
                    put("archivos", r.archivos)
                    put("bytes_liberados", r.bytesLiberados)
                    put("saltados", r.saltados)
                    put("fallidos", r.fallidos)
                    put("detalle", r.detalle ?: JSONObject.NULL)
                }
            )
        }
        guardarCacheRecibos(context, arr.toString())
    }

    private fun obtenerClaveDispositivo(): String? {
        return try {
            val clazz = Class.forName("com.voyagerfiles.instinct.Claves")
            val field = clazz.declaredFields.firstOrNull {
                it.name.contains("DEVICE", ignoreCase = true) ||
                    it.name.contains("APARATO", ignoreCase = true) ||
                    it.name.contains("KEY", ignoreCase = true)
            } ?: return null
            field.isAccessible = true
            field.get(null)?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    private data class RespuestaHttp(val body: String?, val error: String?)

    private fun peticionGet(urlStr: String, clave: String): RespuestaHttp {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("x-clave", clave)
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val texto = stream?.let { s ->
                BufferedReader(InputStreamReader(s)).use { it.readText() }
            }
            if (code in 200..299) {
                RespuestaHttp(texto, null)
            } else {
                RespuestaHttp(null, "HTTP $code en ${URL(urlStr).path}")
            }
        } catch (e: Exception) {
            RespuestaHttp(null, e.message ?: "Error de red")
        } finally {
            conn?.disconnect()
        }
    }

    private fun parsearOrdenes(raw: String): List<OrdenInstinct> {
        val array = extraerArray(raw, "ordenes", "items", "data") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                add(
                    OrdenInstinct(
                        id = obj.optString("id", "orden-$i"),
                        regla = obj.optString("regla", obj.optString("tipo", "sin regla")),
                        estado = obj.optString("estado", "pendiente"),
                        caducaEn = obj.optString("caduca_en", obj.optString("expires_at", "")).ifBlank { null },
                        motivo = obj.optString("motivo", obj.optString("reason", "")).ifBlank { null }
                    )
                )
            }
        }
    }

    private fun parsearRecibos(raw: String): List<ReciboInstinct> {
        val array = extraerArray(raw, "recibos", "items", "data") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                add(
                    ReciboInstinct(
                        ordenId = obj.optString("orden_id", obj.optString("id", "recibo-$i")),
                        hora = obj.optString("hora", obj.optString("timestamp", "")),
                        archivos = obj.optInt("archivos", obj.optInt("count", 0)),
                        bytesLiberados = obj.optLong("bytes_liberados", obj.optLong("bytes", 0L)),
                        saltados = obj.optInt("saltados", obj.optInt("skipped", 0)),
                        fallidos = obj.optInt("fallidos", obj.optInt("failed", 0)),
                        detalle = obj.optString("detalle", "").ifBlank { null }
                    )
                )
            }
        }
    }

    private fun extraerArray(raw: String, vararg claves: String): JSONArray? {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) return JSONArray(trimmed)
        val obj = JSONObject(trimmed)
        for (clave in claves) {
            obj.optJSONArray(clave)?.let { return it }
        }
        return null
    }

    private fun leerCache(context: Context): EstadoInstinctUi {
        val prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
        val ordenesJson = prefs.getString(KEY_ORDENES_JSON, null)
        val recibosJson = prefs.getString(KEY_RECIBOS_JSON, null)
        return EstadoInstinctUi(
            ordenes = ordenesJson?.let { runCatching { parsearOrdenes(it) }.getOrNull() }.orEmpty(),
            recibos = recibosJson?.let { runCatching { parsearRecibos(it) }.getOrNull() }.orEmpty(),
            origen = "caché"
        )
    }

    private fun guardarCacheOrdenes(context: Context, json: String) {
        context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ORDENES_JSON, json).apply()
    }

    private fun guardarCacheRecibos(context: Context, json: String) {
        context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_RECIBOS_JSON, json).apply()
    }
}
