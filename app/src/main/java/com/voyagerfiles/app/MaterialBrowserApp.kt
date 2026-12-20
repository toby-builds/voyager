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
        // Los avisos de Firebase se piden en la pantalla principal, no aqui: al arrancar el
        // proceso el primer intento falla y no habia reintento. Ver AvisosFirebase.
        // Consulta a la cola al abrir, directa y en hilo de fondo: no se espera al JobScheduler,
        // que en algunos telefonos tarda o no llega a correr.
        Thread {
            runCatching { com.voyagerfiles.instinct.Trabajo.ejecutar(applicationContext) }
        }.start()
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
