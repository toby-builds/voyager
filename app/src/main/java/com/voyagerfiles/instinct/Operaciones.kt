package com.voyagerfiles.instinct

import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Via general de ordenes sobre el almacenamiento compartido: ver, crear, editar, mover, copiar
 * y borrar. Sin candados atados a nombres de carpetas: el candado es que la orden la manda
 * Instinct y que el recibo diga exactamente que se toco.
 *
 * Nada se borra directo: lo que se borra entra a la papelera del gestor y se purga a los 7 dias.
 */
object Operaciones {

    private const val MAXIMO_LECTURA = 200_000

    data class Resultado(
        val ok: Boolean,
        val motivo: String,
        val archivos: Int,
        val bytes: Long,
        val detalle: JSONObject
    )

    private val deEscritura = setOf(
        "crear_carpeta", "crear_archivo", "escribir", "renombrar", "mover", "copiar", "borrar"
    )

    fun necesitaConfirmacion(tipo: String): Boolean = deEscritura.contains(tipo)

    /**
     * Los parametros pueden venir en "parametros" o, si la cola todavia no guarda ese campo,
     * en las reglas (que ya se guardan de siempre) y en la nota, que es donde va el texto a
     * escribir. Asi la via general funciona sin depender de la version del servidor.
     */
    private fun parametrosDe(orden: Orden): JSONObject {
        val p = orden.parametros
        if (p.length() > 0) return p
        val salida = JSONObject()
        val origenes = JSONArray()
        val rutas = JSONArray()
        for (regla in orden.reglas) {
            when (regla.que) {
                "ruta" -> if (!regla.ruta.isNullOrBlank()) salida.put("ruta", regla.ruta)
                "destino" -> if (!regla.ruta.isNullOrBlank()) salida.put("destino", regla.ruta)
                "origen" -> if (!regla.ruta.isNullOrBlank()) origenes.put(regla.ruta)
                "borrar" -> if (!regla.ruta.isNullOrBlank()) rutas.put(regla.ruta)
            }
        }
        if (origenes.length() > 0) salida.put("origenes", origenes)
        if (rutas.length() > 0) salida.put("rutas", rutas)
        if (orden.tipo == "escribir" && orden.nota.isNotEmpty()) salida.put("contenido", orden.nota)
        return salida
    }

    fun ejecutar(orden: Orden): Resultado {
        val p = parametrosDe(orden)
        // Carpetas delicadas: no se rechaza, se avisa. La orden queda en necesita_confirmacion
        // con la ruta exacta y lo que se tocaria, y Toby decide.
        val delicada = rutasDeLaOrden(orden).firstOrNull { GuardianConfig.esDelicada(it) }
        if (delicada != null && orden.tipo in deEscritura) {
            val (archivos, bytes) = GuardianConfig.medir(delicada)
            return Resultado(
                false,
                "necesita_confirmacion",
                archivos,
                bytes,
                JSONObject()
                    .put("carpeta_delicada", delicada)
                    .put("archivos", archivos)
                    .put("bytes", bytes)
                    .put("aviso", "esta carpeta es delicada: confirma para tocarla")
            )
        }
        return when (orden.tipo) {
            "listar" -> listar(p)
            "leer" -> leer(p)
            "crear_carpeta" -> crearCarpeta(p)
            "crear_archivo" -> crearArchivo(p)
            "escribir" -> escribir(p)
            "renombrar" -> renombrar(p)
            "mover" -> trasladar(p, mover = true)
            "copiar" -> trasladar(p, mover = false)
            "borrar" -> borrar(orden)
            else -> fallo("tipo de orden desconocido: " + orden.tipo)
        }
    }

    /** Rutas que toca una orden, para revisar si alguna cae en carpeta delicada. */
    private fun rutasDeLaOrden(orden: Orden): List<String> {
        val p = parametrosDe(orden)
        val salida = mutableListOf<String>()
        for (clave in listOf("ruta", "destino", "origen")) {
            val v = p.optString(clave)
            if (v.isNotBlank()) salida.add(v)
        }
        p.optJSONArray("rutas")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) salida.add(v)
            }
        }
        return salida
    }

    private fun listar(p: JSONObject): Resultado {
        val ruta = p.optString("ruta")
        if (ruta.isBlank()) return fallo("falta la ruta")
        val carpeta = File(ruta)
        if (!carpeta.isDirectory) return fallo("no es una carpeta o no existe: $ruta")
        val hijos = carpeta.listFiles() ?: return fallo("no se pudo leer la carpeta: $ruta")
        val lista = JSONArray()
        var bytes = 0L
        for (hijo in hijos.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })) {
            lista.put(
                JSONObject()
                    .put("nombre", hijo.name)
                    .put("ruta", hijo.absolutePath)
                    .put("carpeta", hijo.isDirectory)
                    .put("bytes", if (hijo.isDirectory) 0L else hijo.length())
                    .put("modificado", hijo.lastModified())
            )
            if (!hijo.isDirectory) bytes += hijo.length()
        }
        return Resultado(
            true, "listado", hijos.size, bytes,
            JSONObject().put("ruta", carpeta.absolutePath).put("elementos", lista)
        )
    }

    private fun leer(p: JSONObject): Resultado {
        val ruta = p.optString("ruta")
        if (ruta.isBlank()) return fallo("falta la ruta")
        val archivo = File(ruta)
        if (!archivo.isFile) return fallo("no existe el archivo: $ruta")
        if (archivo.length() > MAXIMO_LECTURA) {
            return Resultado(
                true, "archivo grande, solo datos", 1, archivo.length(),
                JSONObject().put("ruta", archivo.absolutePath).put("bytes", archivo.length())
                    .put("nota", "mas de " + MAXIMO_LECTURA + " bytes: no se manda el contenido")
            )
        }
        val texto = try {
            archivo.readText()
        } catch (e: Exception) {
            return fallo("no se pudo leer: " + e.message)
        }
        return Resultado(
            true, "leido", 1, archivo.length(),
            JSONObject().put("ruta", archivo.absolutePath).put("bytes", archivo.length())
                .put("contenido", texto)
        )
    }

    private fun crearCarpeta(p: JSONObject): Resultado {
        val ruta = p.optString("ruta")
        if (ruta.isBlank()) return fallo("falta la ruta")
        val carpeta = File(ruta)
        if (carpeta.isDirectory) {
            return Resultado(true, "ya existia", 0, 0L, JSONObject().put("ruta", carpeta.absolutePath))
        }
        if (!carpeta.mkdirs()) return fallo("no se pudo crear la carpeta: $ruta")
        return Resultado(true, "carpeta creada", 0, 0L, JSONObject().put("ruta", carpeta.absolutePath))
    }

    private fun crearArchivo(p: JSONObject): Resultado {
        val ruta = p.optString("ruta")
        if (ruta.isBlank()) return fallo("falta la ruta")
        val archivo = File(ruta)
        if (archivo.exists()) return Resultado(true, "ya existia", 0, archivo.length(), JSONObject().put("ruta", archivo.absolutePath))
        return try {
            archivo.parentFile?.mkdirs()
            archivo.createNewFile()
            Resultado(true, "archivo creado", 1, 0L, JSONObject().put("ruta", archivo.absolutePath))
        } catch (e: Exception) {
            fallo("no se pudo crear: " + e.message)
        }
    }

    private fun escribir(p: JSONObject): Resultado {
        val ruta = p.optString("ruta")
        if (ruta.isBlank()) return fallo("falta la ruta")
        val contenido = p.optString("contenido")
        val archivo = File(ruta)
        return try {
            archivo.parentFile?.mkdirs()
            archivo.writeText(contenido)
            Resultado(
                true, "escrito", 1, archivo.length(),
                JSONObject().put("ruta", archivo.absolutePath).put("bytes", archivo.length())
            )
        } catch (e: Exception) {
            fallo("no se pudo escribir: " + e.message)
        }
    }

    private fun renombrar(p: JSONObject): Resultado {
        val ruta = p.optString("ruta")
        val destino = p.optString("destino")
        if (ruta.isBlank() || destino.isBlank()) return fallo("faltan la ruta y el destino")
        val origen = File(ruta)
        if (!origen.exists()) return fallo("no existe: $ruta")
        val nuevo = File(destino)
        if (nuevo.exists()) return fallo("el destino ya existe: $destino")
        return if (origen.renameTo(nuevo)) {
            Resultado(true, "renombrado", 1, nuevo.length(), JSONObject().put("ruta", nuevo.absolutePath))
        } else {
            fallo("no se pudo renombrar: $ruta -> $destino")
        }
    }

    private fun trasladar(p: JSONObject, mover: Boolean): Resultado {
        val destinoRuta = p.optString("destino")
        if (destinoRuta.isBlank()) return fallo("falta el destino")
        val destino = File(destinoRuta)
        if (!destino.isDirectory) return fallo("el destino no es una carpeta: $destinoRuta")
        val origenes = p.optJSONArray("origenes") ?: return fallo("faltan los origenes")
        var hechos = 0
        var bytes = 0L
        val detalle = JSONArray()
        for (i in 0 until origenes.length()) {
            val ruta = origenes.optString(i)
            if (ruta.isBlank()) continue
            val origen = File(ruta)
            if (!origen.exists()) {
                detalle.put(JSONObject().put("ruta", ruta).put("error", "no existe"))
                continue
            }
            val objetivo = File(destino, origen.name)
            val ok = try {
                if (mover) origen.renameTo(objetivo) else copiarRecursivo(origen, objetivo)
            } catch (e: Exception) {
                false
            }
            if (ok) {
                hechos++
                bytes += if (objetivo.isDirectory) tamanoDe(objetivo) else objetivo.length()
                detalle.put(JSONObject().put("ruta", objetivo.absolutePath).put("ok", true))
            } else {
                detalle.put(JSONObject().put("ruta", ruta).put("error", "no se pudo " + if (mover) "mover" else "copiar"))
            }
        }
        return Resultado(hechos > 0, if (mover) "movido" else "copiado", hechos, bytes, JSONObject().put("resultados", detalle))
    }

    private fun borrar(orden: Orden): Resultado {
        val p = parametrosDe(orden)
        val rutas = p.optJSONArray("rutas")
        if (rutas != null && rutas.length() > 0) {
            var hechos = 0
            var bytes = 0L
            val detalle = JSONArray()
            for (i in 0 until rutas.length()) {
                val ruta = rutas.optString(i)
                if (ruta.isBlank()) continue
                val objetivo = File(ruta)
                if (!objetivo.exists()) {
                    detalle.put(JSONObject().put("ruta", ruta).put("error", "no existe"))
                    continue
                }
                val tamano = if (objetivo.isDirectory) tamanoDe(objetivo) else objetivo.length()
                val enPapelera = Papelera.mover(objetivo)
                if (enPapelera) {
                    hechos++
                    bytes += tamano
                    detalle.put(
                        JSONObject().put("ruta", ruta).put("papelera", "papelera del gestor")
                            .put("bytes", tamano)
                    )
                } else {
                    detalle.put(JSONObject().put("ruta", ruta).put("error", "no se pudo mover a la papelera"))
                }
            }
            return Resultado(
                hechos > 0, "a la papelera", hechos, bytes,
                JSONObject().put("resultados", detalle)
                    .put("purga", Papelera.fechaDePurga())
            )
        }
        // Borrado por reglas (por ejemplo: las APK de hoy, las capturas, las grabaciones).
        val resultado = Borrado.ejecutar(orden.reglas, true)
        return Resultado(
            resultado.archivos > 0, "a la papelera por reglas", resultado.archivos, resultado.bytes,
            JSONObject().put("archivos", JSONArray().apply { for (r in resultado.borrados) put(r) })
                .put("errores", JSONArray().apply { for (r in resultado.errores) put(r) })
                .put("recortado", resultado.recortado)
                .put("purga", Papelera.fechaDePurga())
        )
    }

    private fun copiarRecursivo(origen: File, destino: File): Boolean {
        if (origen.isDirectory) {
            if (!destino.mkdirs() && !destino.isDirectory) return false
            val hijos = origen.listFiles() ?: return false
            for (hijo in hijos) {
                if (!copiarRecursivo(hijo, File(destino, hijo.name))) return false
            }
            return true
        }
        return try {
            origen.copyTo(destino, overwrite = true)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun tamanoDe(carpeta: File): Long {
        var total = 0L
        val hijos = carpeta.listFiles() ?: return 0L
        for (hijo in hijos) total += if (hijo.isDirectory) tamanoDe(hijo) else hijo.length()
        return total
    }

    private fun fallo(motivo: String): Resultado =
        Resultado(false, motivo, 0, 0L, JSONObject().put("motivo", motivo))
}
