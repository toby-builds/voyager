package com.voyagerfiles.instinct

/**
 * Datos de conexion con la cola de ordenes.
 * El valor de CLAVE_APARATO se sustituye en la compilacion por la clave real del
 * aparato (secreto COLA_DEVICE_KEY del repositorio).
 */
object Claves {
    const val URL_BASE = "https://archivos-cola.cesarronier.workers.dev"
    const val CLAVE_APARATO = "SIN_CLAVE"
    const val DISPOSITIVO = "tecno-pova-4"
    // Toby abrio el borrado general: el gestor tiene permiso para todo el almacenamiento
    // compartido. Los candados que quedan: la orden la manda solo Instinct con confirmado=true,
    // nunca se borran carpetas, y el recibo dice archivo por archivo lo que se borro.
    const val PERMITIR_BORRADO = true
    // Papelera interna confirmada por Toby: lo borrado va a la papelera 7 dias antes de irse.
    const val PERMITIR_PAPELERA = true
}
