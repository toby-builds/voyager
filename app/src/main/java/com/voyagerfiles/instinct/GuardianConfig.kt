package com.voyagerfiles.instinct

import android.content.Context
import android.os.Environment
import java.io.File

object GuardianConfig {

    const val PREFS_NAME = "gestor_instinct_guardian"
    private const val KEY_PERMITIDAS = "carpetas_permitidas"
    private const val KEY_INTOCABLES_EXTRA = "carpetas_intocables_extra"
    private const val KEY_BORRADO_ACTIVO = "borrado_activo"
    private const val KEY_MODO_PRUEBA_30M = "modo_prueba_30m_hasta"
    private const val KEY_UMBRAL_ESPACIO = "umbral_espacio_pct"

    /** Bandera dura de tanda 1: el borrado permanece apagado salvo activación explícita. */
    const val BORRADO_HABILITADO_EN_COMPILACION = false

    val carpetasPermitidasPorDefecto: Set<String> by lazy {
        val root = Environment.getExternalStorageDirectory().absolutePath
        setOf(
            "$root/Download",
            "$root/DCIM/Screenshots",
            "$root/DCIM/Screen recordings",
            "$root/Pictures/Screenshots",
            "$root/Movies/Screen recordings",
            "$root/Gestor"
        ).map(::normalizarRuta).toSet()
    }

    val carpetasIntocablesSiempre: Set<String> by lazy {
        val root = Environment.getExternalStorageDirectory().absolutePath
        setOf(
            "$root/Android/data",
            "$root/Android/obb",
            "$root/Android/media",
            "$root/Android/media/com.whatsapp",
            "$root/DCIM/Camera",
            "$root/Documents",
            "$root/WhatsApp",
            "$root/Gestor/Papelera"
        ).map(::normalizarRuta).toSet()
    }

    /** Una ruta es delicada si cae dentro de una de estas carpetas (datos de otras apps, WhatsApp, camara, documentos). */
    fun esDelicada(ruta: String): Boolean {
        val limpia = normalizarRuta(ruta)
        return carpetasIntocablesSiempre.any { limpia == it || limpia.startsWith(it + File.separator) }
    }

    /** Cuenta archivos y bytes de una ruta, para decir en el recibo que se tocaria. */
    fun medir(ruta: String): Pair<Int, Long> {
        val f = File(ruta)
        if (!f.exists()) return 0 to 0L
        if (f.isFile) return 1 to f.length()
        var archivos = 0
        var bytes = 0L
        f.walkTopDown().forEach { if (it.isFile) { archivos++; bytes += it.length() } }
        return archivos to bytes
    }

    fun normalizarRuta(ruta: String): String =
        File(ruta).absolutePath.trimEnd('/')

    fun obtenerPermitidas(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val guardadas = prefs.getStringSet(KEY_PERMITIDAS, null)
        val base = guardadas?.map(::normalizarRuta)?.toMutableSet()
            ?: carpetasPermitidasPorDefecto.toMutableSet()
        base.removeAll(carpetasIntocablesSiempre)
        return base.toSortedSet()
    }

    fun guardarPermitidas(context: Context, rutas: Set<String>) {
        val limpias = rutas
            .map(::normalizarRuta)
            .filter { it.isNotBlank() }
            .filterNot { esIntocableSiempre(it) }
            .toSet()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_PERMITIDAS, limpias)
            .apply()
    }

    fun obtenerIntocablesExtra(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_INTOCABLES_EXTRA, emptySet())
            .orEmpty()
            .map(::normalizarRuta)
            .filter { it.isNotBlank() }
            .toSortedSet()
    }

    fun guardarIntocablesExtra(context: Context, rutas: Set<String>) {
        val limpias = rutas
            .map(::normalizarRuta)
            .filter { it.isNotBlank() }
            .toSet()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_INTOCABLES_EXTRA, limpias)
            .apply()
    }

    fun esIntocableSiempre(ruta: String): Boolean {
        val norm = normalizarRuta(ruta)
        return carpetasIntocablesSiempre.any { fijo ->
            norm == fijo || norm.startsWith("$fijo/")
        }
    }

    fun esIntocable(context: Context, ruta: String): Boolean {
        val norm = normalizarRuta(ruta)
        if (esIntocableSiempre(norm)) return true
        return obtenerIntocablesExtra(context).any { extra ->
            norm == extra || norm.startsWith("$extra/")
        }
    }

    fun estaPermitida(context: Context, ruta: String): Boolean {
        val norm = normalizarRuta(ruta)
        if (esIntocable(context, norm)) return false
        return obtenerPermitidas(context).any { permitida ->
            norm == permitida || norm.startsWith("$permitida/")
        }
    }

    fun borradoActivo(context: Context): Boolean {
        if (!BORRADO_HABILITADO_EN_COMPILACION) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_BORRADO_ACTIVO, false)
    }

    fun establecerBorradoActivo(context: Context, activo: Boolean) {
        val efectivo = activo && BORRADO_HABILITADO_EN_COMPILACION
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BORRADO_ACTIVO, efectivo)
            .apply()
    }

    fun activarModoPrueba30Min(context: Context) {
        val hasta = System.currentTimeMillis() + 30L * 60L * 1000L
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_MODO_PRUEBA_30M, hasta)
            .apply()
    }

    fun modoPrueba30MinActivo(context: Context): Boolean {
        val hasta = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_MODO_PRUEBA_30M, 0L)
        return System.currentTimeMillis() < hasta
    }

    fun obtenerUmbralEspacioPct(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_UMBRAL_ESPACIO, 50)
            .coerceIn(10, 95)
    }

    fun guardarUmbralEspacioPct(context: Context, pct: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_UMBRAL_ESPACIO, pct.coerceIn(10, 95))
            .apply()
    }

    fun evaluarCandidato(
        context: Context,
        rutaArchivo: String,
        nombreExacto: String?,
        antiguedadMinimaMs: Long?
    ): DecisionGuardian {
        val archivo = File(normalizarRuta(rutaArchivo))
        val ruta = archivo.absolutePath

        if (esIntocableSiempre(ruta)) {
            return DecisionGuardian(false, "intocable_sistema", "Carpeta intocable del sistema")
        }
        if (esIntocable(context, ruta)) {
            return DecisionGuardian(false, "intocable_usuario", "Marcada como intocable por el usuario")
        }
        if (!estaPermitida(context, ruta)) {
            return DecisionGuardian(false, "fuera_permitidas", "Fuera de carpetas permitidas")
        }
        if (nombreExacto != null && archivo.name != nombreExacto) {
            return DecisionGuardian(false, "nombre_no_coincide", "No coincide el nombre exacto")
        }
        if (antiguedadMinimaMs != null && archivo.exists()) {
            val edad = System.currentTimeMillis() - archivo.lastModified()
            if (edad < antiguedadMinimaMs) {
                return DecisionGuardian(false, "antiguedad_insuficiente", "Aún no cumple la antigüedad")
            }
        }
        if (!borradoActivo(context)) {
            return DecisionGuardian(false, "borrado_apagado", "Borrado desactivado por bandera")
        }
        return DecisionGuardian(true, "permitido", "Cumple reglas del perro guardián")
    }

    data class DecisionGuardian(
        val permitido: Boolean,
        val codigo: String,
        val motivo: String
    )
}
