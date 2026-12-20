package com.voyagerfiles.instinct

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

object Trabajo {

    fun ejecutar(context: Context) {
        val ordenes = try {
            Cola.obtenerOrdenes()
        } catch (e: Exception) {
            Log.i("Gestor", "Cola: no se pudo leer la cola: " + (e.message ?: ""))
            return
        }
        Log.i("Gestor", "Cola: " + ordenes.size + " ordenes pendientes")
        if (ordenes.isEmpty()) return
        // Antes de trabajar, se purga lo que ya cumplio los 7 dias en la papelera.
        try {
            Papelera.vaciarViejas()
        } catch (e: Exception) {
            // Si falla la purga no se pierde nada: se reintenta en la proxima vuelta.
        }
        for (orden in ordenes) {
            when (orden.tipo) {
                "contar" -> contar(context, orden)
                // Subir va en su propio servicio: un archivo grande no cabe en el rato que el
                // sistema le da a un trabajo en segundo plano.
                "subir" -> subir(context, orden)
                else -> ejecutarGeneral(context, orden)
            }
        }
    }

    private fun ejecutarGeneral(context: Context, orden: Orden) {
        if (!tieneAcceso(context)) {
            Cola.enviarRecibo(
                orden.id, "necesita_permiso", 0, 0L,
                JSONObject().put("motivo", "falta el acceso a todos los archivos")
            )
            Avisos.mostrar(
                context,
                "Instinct necesita permiso",
                "Toca aqui y dale \"Acceso a todos los archivos\" para poder trabajar con los archivos.",
                abrirPermiso = true
            )
            return
        }
        // El unico candado: lo que crea, edita, mueve o borra viene confirmado desde Instinct.
        if (Operaciones.necesitaConfirmacion(orden.tipo) && !orden.confirmado) {
            rechazar(orden, "la orden no viene confirmada; no se toco nada")
            return
        }
        val resultado = Operaciones.ejecutar(orden)
        val detalle = JSONObject().apply {
            put("tipo", orden.tipo)
            put("confirmada", orden.confirmado)
            put("motivo", resultado.motivo)
            put("bytes", resultado.bytes)
            put("papelera", Claves.PERMITIR_PAPELERA)
            put("detalle", resultado.detalle)
        }
        // El recibo distingue claramente: hecha, necesita_confirmacion (carpeta delicada) o rechazada.
        val estado = when {
            resultado.ok -> "hecha"
            resultado.motivo == "necesita_confirmacion" -> "necesita_confirmacion"
            else -> "rechazada"
        }
        val enviado = Cola.enviarRecibo(
            orden.id,
            estado,
            resultado.archivos, resultado.bytes, detalle
        )
        Log.i(
            "Gestor",
            "Recibo: id=" + orden.id + " tipo=" + orden.tipo + " estado=" + estado +
                " archivos=" + resultado.archivos + " bytes=" + resultado.bytes + " enviado=" + enviado
        )
    }

    private fun subir(context: Context, orden: Orden) {
        if (!tieneAcceso(context)) {
            Cola.enviarRecibo(
                orden.id, "necesita_permiso", 0, 0L,
                JSONObject().put("motivo", "falta el acceso a todos los archivos")
            )
            Avisos.mostrar(
                context,
                "Instinct necesita permiso",
                "Toca aqui y dale \"Acceso a todos los archivos\" para poder subir tus archivos.",
                abrirPermiso = true
            )
            return
        }
        if (!orden.confirmado) {
            rechazar(orden, "la orden no viene confirmada; no se subio nada")
            return
        }
        // Las carpetas delicadas no se suben sin que Toby lo confirme.
        val origenes = orden.parametros.optJSONArray("origenes") ?: JSONArray()
        for (i in 0 until origenes.length()) {
            val ruta = origenes.optString(i)
            if (ruta.isNotBlank() && GuardianConfig.esDelicada(ruta)) {
                val (archivos, bytes) = GuardianConfig.medir(ruta)
                Cola.enviarRecibo(
                    orden.id, "necesita_confirmacion", archivos, bytes,
                    JSONObject().put("tipo", orden.tipo)
                        .put("motivo", "carpeta delicada")
                        .put("ruta", ruta)
                        .put("archivos", archivos)
                )
                return
            }
        }
        if (ServicioSubida.iniciar(context, orden)) {
            Log.i("Gestor", "Subida: servicio en marcha para la orden " + orden.id)
            return
        }
        // Si el sistema no deja arrancar el servicio, se sube aqui mismo.
        val resultado = Subida.ejecutar(context, orden)
        val detalle = JSONObject().apply {
            put("tipo", orden.tipo)
            put("confirmada", orden.confirmado)
            put("motivo", resultado.motivo)
            put("bytes", resultado.bytes)
            put("detalle", resultado.detalle)
        }
        Cola.enviarRecibo(
            orden.id,
            if (resultado.ok) "hecha" else "rechazada",
            resultado.archivos, resultado.bytes, detalle
        )
    }

    private fun contar(context: Context, orden: Orden) {
        if (!tieneAcceso(context)) {
            val detalle = JSONObject().put("motivo", "falta el acceso a todos los archivos")
            Cola.enviarRecibo(orden.id, "necesita_permiso", 0, 0L, detalle)
            Avisos.mostrar(
                context,
                "Instinct necesita permiso",
                "Toca aqui y dale \"Acceso a todos los archivos\" para poder contar y limpiar.",
                abrirPermiso = true
            )
            return
        }
        val conteo = Contador.contarApksDeHoy()
        val detalle = JSONObject().apply {
            put("modelo", Build.MODEL)
            put("android", Build.VERSION.RELEASE)
            put("reglas", JSONArray().apply {
                for (regla in orden.reglas) put(JSONObject().put("que", regla.que))
            })
            put("dentro_de_permitidas", conteo.permitidos)
            put("bytes_en_permitidas", conteo.permitidosBytes)
            put("carpetas", JSONArray().apply {
                for (carpeta in conteo.carpetas.take(15)) {
                    put(
                        JSONObject()
                            .put("ruta", carpeta.ruta)
                            .put("archivos", carpeta.archivos)
                            .put("bytes", carpeta.bytes)
                    )
                }
            })
        }
        // Regla de Toby: el trabajo interno (conteo, guardian, duplicados) se reporta a la cola
        // en silencio. En el telefono solo aparece lo que pida una decision o una accion suya.
        Cola.enviarRecibo(orden.id, "hecha", conteo.archivos, conteo.bytes, detalle)
    }

    private fun rechazar(orden: Orden, motivo: String) {
        val detalle = JSONObject().put("motivo", motivo)
        Cola.enviarRecibo(orden.id, "rechazada", 0, 0L, detalle)
    }

    private fun tieneAcceso(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager()
        }
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }
}
