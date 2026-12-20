package com.voyagerfiles.instinct

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * La marca de Instinct en la lista de archivos.
 *
 * Dos marcas, aprobadas por Toby:
 * - Carpeta creada por Instinct: icono y nombre en vino, y la fecha sobre fondo vino claro.
 *   Se queda marcada siempre.
 * - Elemento tocado por Instinct (creado, editado, movido, copiado o renombrado): el nombre
 *   queda sobre fondo vino claro y la fecha en vino. La marca se apaga sola cuando la fecha
 *   y el tamano del archivo ya no son los que quedaron guardados, o sea cuando Toby lo
 *   cambio por fuera.
 *
 * El candado no depende del nombre de la carpeta: es la fecha y el tamano guardados al tocarlo.
 */
object MarcaInstinct {

    enum class Marca { NINGUNA, CREADO, TOCADO }

    private const val PREFERENCIAS = "marcas_instinct"
    private const val CLAVE = "marcas"
    private const val CREADO = "creado"
    private const val TOCADO = "tocado"

    private val candado = Any()
    private var contexto: Context? = null
    private var marcas: MutableMap<String, JSONObject>? = null

    /** Se llama una vez al arrancar la app. */
    fun iniciar(context: Context) {
        synchronized(candado) { contexto = context.applicationContext }
    }

    fun marcarCreado(ruta: String?) {
        if (ruta.isNullOrBlank()) return
        guardar(ruta, CREADO, null)
    }

    fun marcarTocado(ruta: String?) {
        if (ruta.isNullOrBlank()) return
        guardar(ruta, TOCADO, File(ruta))
    }

    fun olvidar(ruta: String?) {
        if (ruta.isNullOrBlank()) return
        val mapa = cargar() ?: return
        synchronized(candado) {
            if (mapa.remove(File(ruta).absolutePath) != null) guardarEnDisco()
        }
    }

    /**
     * Que marca le toca a este elemento. Si estaba tocado y su fecha o su tamano cambiaron,
     * la marca se borra aqui mismo y no vuelve.
     */
    fun marcaDe(ruta: String?, esCarpeta: Boolean, modificado: Long, tamano: Long): Marca {
        if (ruta.isNullOrBlank()) return Marca.NINGUNA
        val mapa = cargar() ?: return Marca.NINGUNA
        val entrada = synchronized(candado) { mapa[File(ruta).absolutePath] } ?: return Marca.NINGUNA
        return when (entrada.optString("tipo")) {
            CREADO -> Marca.CREADO
            TOCADO -> {
                val mismaFecha = entrada.optLong("modificado", -1L) == modificado
                val mismoTamano = entrada.optLong("tamano", -1L) == tamano
                if (mismaFecha && mismoTamano) {
                    Marca.TOCADO
                } else {
                    // Toby lo cambio por fuera: la marca se apaga y no se vuelve a encender.
                    olvidar(ruta)
                    Marca.NINGUNA
                }
            }
            else -> Marca.NINGUNA
        }
    }

    private fun guardar(ruta: String, tipo: String, archivo: File?) {
        val mapa = cargar() ?: return
        val entrada = JSONObject().put("tipo", tipo)
        if (tipo == TOCADO && archivo != null) {
            entrada.put("modificado", archivo.lastModified())
            entrada.put("tamano", archivo.length())
        }
        synchronized(candado) {
            mapa[File(ruta).absolutePath] = entrada
            guardarEnDisco()
        }
    }

    private fun cargar(): MutableMap<String, JSONObject>? {
        synchronized(candado) {
            marcas?.let { return it }
            val ctx = contexto ?: return null
            val crudo = ctx.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE)
                .getString(CLAVE, null) ?: return mutableMapOf<String, JSONObject>().also { marcas = it }
            val mapa = mutableMapOf<String, JSONObject>()
            runCatching {
                val objeto = JSONObject(crudo)
                for (clave in objeto.keys()) {
                    objeto.optJSONObject(clave)?.let { mapa[clave] = it }
                }
            }
            marcas = mapa
            return mapa
        }
    }

    /** Se llama con el candado tomado. */
    private fun guardarEnDisco() {
        val ctx = contexto ?: return
        val mapa = marcas ?: return
        val objeto = JSONObject()
        for ((clave, valor) in mapa) objeto.put(clave, valor)
        ctx.getSharedPreferences(PREFERENCIAS, Context.MODE_PRIVATE)
            .edit().putString(CLAVE, objeto.toString()).apply()
    }
}
