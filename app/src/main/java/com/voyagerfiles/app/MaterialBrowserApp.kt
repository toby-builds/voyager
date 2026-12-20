package com.voyagerfiles.app

import android.app.Application
import android.content.Intent
import android.content.ClipData
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.voyagerfiles.viewmodel.StorageAnalysisViewModel
import com.voyagerfiles.viewmodel.FileBrowserViewModel
import com.voyagerfiles.data.repository.LocalTrashManager
import com.voyagerfiles.instinct.Koofr
import com.voyagerfiles.instinct.Programacion
import com.voyagerfiles.viewmodel.TransferOperationController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class VoyagerApp : Application(), ViewModelStoreOwner {

    private val arranque = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Marca de Instinct: lo que yo cree o toque queda marcado en la lista de archivos.
        runCatching { com.voyagerfiles.instinct.MarcaInstinct.iniciar(this) }
        // Cola de ordenes: una pasada al abrir y luego cada 15 minutos.
        runCatching { Programacion.programar(this) }
        // Koofr como ubicacion, sembrado una sola vez (sin contrasena: se escribe en la app).
        runCatching { Koofr.sembrar(this) }
        // Conexion de prueba (solo si existe el archivo que deja la prueba en el emulador).
        runCatching { com.voyagerfiles.instinct.ConexionDePrueba.sembrar(this) }
        // Avisos de Firebase: se le dice a la cola cual es el identificador de este telefono,
        // para que pueda despertarlo cuando haya trabajo (sin esperar la revision de 15 minutos).
        runCatching {
            // Que se vea con que datos esta trabajando Firebase y si el telefono tiene los
            // servicios de Google que hacen falta: sin eso, el error no dice nada.
            runCatching {
                val opciones = com.google.firebase.FirebaseApp.getInstance().options
                android.util.Log.i(
                    "Gestor",
                    "Avisos: app=" + opciones.applicationId +
                        " remitente=" + opciones.gcmSenderId +
                        " proyecto=" + opciones.projectId +
                        " clave=" + (opciones.apiKey?.length ?: 0) + " caracteres"
                )
                // Sin dependencia de play-services-base a proposito: solo se registra el paquete
                // que ve la app, que es lo que tiene que coincidir con el de Firebase.
                android.util.Log.i("Gestor", "Avisos: paquete=" + packageName)
            }
            val mensajeria = com.google.firebase.messaging.FirebaseMessaging.getInstance()
            android.util.Log.i("Gestor", "Avisos: pidiendo identificador a Firebase")
            mensajeria.token
                .addOnSuccessListener { aviso ->
                    android.util.Log.i("Gestor", "Avisos: Firebase entrego el identificador (largo=" + aviso.length + ")")
                    runCatching { com.voyagerfiles.instinct.Cola.registrarAviso(aviso) }
                }
                .addOnFailureListener { error ->
                    android.util.Log.i("Gestor", "Avisos: Firebase no entrego identificador: " + (error.message ?: error.javaClass.simpleName))
                    // La cadena completa: el motivo de verdad suele estar en la causa de abajo.
                    val partes = StringBuilder()
                    var causa: Throwable? = error
                    var vueltas = 0
                    while (causa != null && vueltas < 6) {
                        partes.append(causa.javaClass.name).append(": ")
                            .append(causa.message ?: "sin mensaje").append(" | ")
                        causa = causa.cause
                        vueltas++
                    }
                    android.util.Log.i("Gestor", "Avisos: causa completa: " + partes)
                    // El fallo tambien va a la cola: asi se ve desde fuera, sin leer el registro
                    // del telefono.
                    runCatching {
                        com.voyagerfiles.instinct.Cola.enviarRecibo(
                            "aviso-fallo",
                            "aviso_fallo",
                            0,
                            0L,
                            org.json.JSONObject()
                                .put("mensaje", error.message ?: error.javaClass.simpleName)
                                .put("causa", partes.toString())
                                .put("paquete", packageName)
                        )
                    }
                }
                .addOnCompleteListener { tarea ->
                    android.util.Log.i("Gestor", "Avisos: tarea terminada, ok=" + tarea.isSuccessful +
                        " error=" + (tarea.exception?.message ?: "ninguno"))
                }
        }.onFailure { error ->
            // Si Firebase no esta inicializado (falta la configuracion) se dice claro, no en silencio.
            android.util.Log.i("Gestor", "Avisos: no se pudo usar Firebase: " + (error.message ?: error.javaClass.simpleName))
        }
        // Papelera con vencimiento: al abrir la app se borra lo que ya paso de 7 dias.
        arranque.launch {
            runCatching {
                val raices = listOfNotNull(
                    File("/storage/emulated/0"),
                    externalCacheDir?.parentFile
                )
                LocalTrashManager(raices).purgeOlderThan(7)
            }
        }
    }

    override val viewModelStore = ViewModelStore()
    val browserViewModel: FileBrowserViewModel
        get() = ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[FileBrowserViewModel::class.java]
    val storageAnalysisViewModel: StorageAnalysisViewModel
        get() = ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[StorageAnalysisViewModel::class.java]
    val transfers by lazy {
        TransferOperationController(startForeground = { readUris ->
            val intent = Intent(this, TransferService::class.java)
            if (readUris.isNotEmpty()) {
                intent.clipData = ClipData.newRawUri("Transfer sources", Uri.parse(readUris.first())).apply {
                    readUris.drop(1).forEach { addItem(ClipData.Item(Uri.parse(it))) }
                }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            // Android owns these read grants until this service stops, including after task removal.
            ContextCompat.startForegroundService(this, intent)
        })
    }
}
