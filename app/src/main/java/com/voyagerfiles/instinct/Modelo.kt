package com.voyagerfiles.instinct

import org.json.JSONArray
import org.json.JSONObject

data class Regla(val que: String, val desde: String?, val ruta: String?) {
    companion object {
        fun desdeJson(o: JSONObject): Regla = Regla(
            que = o.optString("que"),
            desde = if (o.has("desde")) o.optString("desde") else null,
            ruta = if (o.has("ruta")) o.optString("ruta") else null
        )
    }
}

data class Orden(
    val id: String,
    val tipo: String,
    val reglas: List<Regla>,
    val nota: String,
    val creada: String,
    val expira: String,
    val confirmado: Boolean = false,
    val parametros: JSONObject = JSONObject()
) {
    companion object {
        fun desdeJson(o: JSONObject): Orden {
            val reglas = mutableListOf<Regla>()
            val arreglo = o.optJSONArray("reglas") ?: JSONArray()
            for (i in 0 until arreglo.length()) {
                reglas.add(Regla.desdeJson(arreglo.getJSONObject(i)))
            }
            return Orden(
                id = o.optString("id"),
                tipo = o.optString("tipo"),
                reglas = reglas,
                nota = o.optString("nota"),
                creada = o.optString("creada"),
                expira = o.optString("expira"),
                confirmado = o.optBoolean("confirmado", false) ||
                    reglas.any { it.que == "confirmado" },
                parametros = o.optJSONObject("parametros") ?: JSONObject()
            )
        }
    }

    /** Vuelve a JSON para poder pasarla a otro proceso o servicio. */
    fun aJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("tipo", tipo)
        put("nota", nota)
        put("creada", creada)
        put("expira", expira)
        put("confirmado", confirmado)
        put("parametros", parametros)
        val arreglo = JSONArray()
        for (regla in reglas) {
            val una = JSONObject().put("que", regla.que)
            regla.desde?.let { una.put("desde", it) }
            regla.ruta?.let { una.put("ruta", it) }
            arreglo.put(una)
        }
        put("reglas", arreglo)
    }
}
