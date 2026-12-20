package com.voyagerfiles.security

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.io.File

/**
 * Carpetas que se abren con su propia contrasena.
 *
 * - La contrasena no se guarda: se guarda un hash con sal.
 * - Mientras la app esta abierta, una carpeta desbloqueada queda abierta; al salir de la app
 *   se vuelve a cerrar sola (se limpia el estado en memoria).
 * - El contenido de una carpeta protegida no se muestra hasta que se desbloquea.
 */
object CarpetasProtegidas {

    private const val PREFS = "carpetas_protegidas"
    private const val CLAVE_RUTAS = "rutas"

    // Rutas desbloqueadas en esta sesion de la app.
    private val desbloqueadas = mutableSetOf<String>()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun protegidas(context: Context): Set<String> =
        prefs(context).getStringSet(CLAVE_RUTAS, emptySet())?.toSet() ?: emptySet()

    fun estaProtegida(context: Context, ruta: String): Boolean =
        protegidas(context).any { ruta == it || ruta.startsWith(it + File.separator) }

    fun estaDesbloqueada(ruta: String): Boolean =
        desbloqueadas.any { ruta == it || ruta.startsWith(it + File.separator) }

    fun proteger(context: Context, ruta: String, contrasena: String) {
        require(contrasena.length >= 4) { "la contrasena es muy corta" }
        val sal = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val registro = "v1:" + hex(sal) + ":" + hex(hash(contrasena, sal))
        prefs(context).edit()
            .putString("hash:" + ruta, registro)
            .putStringSet(CLAVE_RUTAS, protegidas(context) + ruta)
            .apply()
        desbloqueadas.add(ruta)
    }

    fun quitarProteccion(context: Context, ruta: String) {
        prefs(context).edit()
            .remove("hash:" + ruta)
            .putStringSet(CLAVE_RUTAS, protegidas(context) - ruta)
            .apply()
        desbloqueadas.remove(ruta)
    }

    fun desbloquear(context: Context, ruta: String, contrasena: String): Boolean {
        val registro = prefs(context).getString("hash:" + ruta, null) ?: return false
        val partes = registro.split(":")
        if (partes.size != 3) return false
        val sal = desdeHex(partes[1])
        val esperado = partes[2]
        val intento = hex(hash(contrasena, sal))
        val ok = MessageDigest.isEqual(esperado.toByteArray(), intento.toByteArray())
        if (ok) desbloqueadas.add(ruta)
        return ok
    }

    /** Al salir de la app: todo se vuelve a cerrar. */
    fun cerrarTodo() = desbloqueadas.clear()

    private fun hash(contrasena: String, sal: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(sal)
        md.update(contrasena.toByteArray())
        return md.digest()
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun desdeHex(texto: String): ByteArray =
        ByteArray(texto.length / 2) { i -> texto.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
