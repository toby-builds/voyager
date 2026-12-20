package com.voyagerfiles.util

/**
 * Nombres que se ven en pantalla para las carpetas que crea el sistema.
 *
 * Android nombra esas carpetas en ingles (DCIM, Documents, Download...) y asi aparecian en la
 * lista. Aca se traducen solo para mostrar: el nombre real del disco no se toca, y si el archivo
 * o la carpeta se llama distinto a lo que hay en la tabla, se muestra tal cual esta.
 */
object NombresEnEspanol {

    private val carpetas = mapOf(
        "alarms" to "Alarmas",
        "android" to "Android",
        "audiobooks" to "Audiolibros",
        "dcim" to "Cámara",
        "documents" to "Documentos",
        "download" to "Descargas",
        "downloads" to "Descargas",
        "movies" to "Películas",
        "music" to "Música",
        "notifications" to "Notificaciones",
        "pictures" to "Imágenes",
        "podcasts" to "Podcasts",
        "recordings" to "Grabaciones",
        "ringtones" to "Timbres",
        "screenshots" to "Capturas",
        "videos" to "Vídeos"
    )

    /** Nombre para mostrar: traduce las carpetas del sistema y deja todo lo demas igual. */
    fun de(nombre: String, esCarpeta: Boolean): String {
        if (!esCarpeta) return nombre
        return carpetas[nombre.trim().lowercase()] ?: nombre
    }

    /** Igual que [de] pero para un tramo de la ruta, que siempre es una carpeta. */
    fun deCarpeta(nombre: String): String = carpetas[nombre.trim().lowercase()] ?: nombre
}
