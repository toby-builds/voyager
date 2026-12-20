package com.voyagerfiles.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaMetadataRetriever
import android.util.Log
import java.io.File
import java.nio.ByteBuffer

/**
 * Comprime un video usando solo lo que trae Android (MediaCodec, MediaMuxer).
 * No usa internet ni librerias externas.
 *
 * - Reduce el lado mayor a [Opciones.ladoMaximo] como mucho y baja el bitrate.
 * - Copia el audio tal cual (sin recodificar), asi no se pierde calidad de sonido.
 * - Si el primer intento no baja el peso, reintenta con menos bitrate.
 * - Nunca deja un archivo mas pesado que el original.
 * - Informa progreso de 0 a 100 y se puede cancelar.
 */
object CompresorVideo {

    private const val ETIQUETA = "Gestor"

    data class Opciones(
        val ladoMaximo: Int = 1280,
        val bitrateKbps: Int = 2_500,
        val fps: Int = 30
    )

    class Cancelado : Exception("compresion cancelada")

    fun bitrateFuente(archivo: File): Int {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(archivo.absolutePath)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
        } catch (e: Exception) {
            0
        } finally {
            runCatching { r.release() }
        }
    }

    fun medir(archivo: File): Triple<Int, Int, Long> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(archivo.absolutePath)
            val ancho = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val alto = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val duracion = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            Triple(ancho, alto, duracion)
        } catch (e: Exception) {
            Triple(0, 0, 0L)
        } finally {
            runCatching { r.release() }
        }
    }

    /**
     * Bitrate de salida, en bits por segundo. Toma el menor entre el techo de la calidad elegida,
     * lo que pide el tamano de la imagen y lo que ya trae el original (medido por el peso del
     * archivo y su duracion, que es mas confiable que el dato que trae el propio video).
     */
    fun bitrateObjetivo(
        entrada: File,
        opciones: Opciones,
        ancho: Int,
        alto: Int,
        duracionMs: Long
    ): Long {
        val porMeta = bitrateFuente(entrada).toLong()
        val porArchivo = if (duracionMs > 0) entrada.length() * 8_000L / duracionMs else 0L
        val fuente = when {
            porMeta > 0 && porArchivo > 0 -> minOf(porMeta, porArchivo)
            else -> maxOf(porMeta, porArchivo)
        }
        val porPixeles = (ancho.toLong() * alto.toLong() * opciones.fps * 0.10).toLong()
        val techo = minOf(opciones.bitrateKbps * 1000L, maxOf(200_000L, porPixeles))
        return if (fuente > 0) minOf(techo, maxOf(150_000L, (fuente * 0.6).toLong())) else techo
    }

    /**
     * Comprime [entrada] en [salida]. Devuelve la salida si salio bien y pesa menos que el original.
     * [progreso] recibe 0..100. [cancelado] se consulta en cada vuelta.
     */
    fun comprimir(
        entrada: File,
        salida: File,
        opciones: Opciones = Opciones(),
        progreso: (Int) -> Unit = {},
        cancelado: () -> Boolean = { false }
    ): Result<File> = runCatching {
        require(entrada.exists()) { "el video no existe" }
        val (anchoOriginal, altoOriginal, duracionMs) = medir(entrada)
        require(anchoOriginal > 0 && altoOriginal > 0) { "no se pudo leer el video" }

        val escala = minOf(1f, opciones.ladoMaximo.toFloat() / maxOf(anchoOriginal, altoOriginal))
        val ancho = ((anchoOriginal * escala).toInt() / 2 * 2).coerceAtLeast(2)
        val alto = ((altoOriginal * escala).toInt() / 2 * 2).coerceAtLeast(2)

        var bits = bitrateObjetivo(entrada, opciones, ancho, alto, duracionMs)
        Log.i(ETIQUETA, "Comprimir: original=${entrada.length()} bytes, ${ancho}x$alto, objetivo=$bits bps")

        var mejor: File? = null
        for (intento in 0 until 3) {
            if (cancelado()) throw Cancelado()
            val destino = File(salida.parentFile, salida.name + ".intento$intento")
            destino.delete()
            val desde = intento * 100 / 3
            val hasta = (intento + 1) * 100 / 3
            // Si el aparato no respeta el bitrate, bajar tambien el tamano de la imagen.
            val factor = listOf(1.0, 0.75, 0.5)[intento]
            val anchoI = ((ancho * factor).toInt() / 2 * 2).coerceAtLeast(2)
            val altoI = ((alto * factor).toInt() / 2 * 2).coerceAtLeast(2)
            val r = runCatching {
                unaPasada(
                    entrada = entrada,
                    salida = destino,
                    ancho = anchoI,
                    alto = altoI,
                    bitrateBps = bits,
                    fps = opciones.fps,
                    progreso = { p -> progreso(desde + p * (hasta - desde) / 100) },
                    cancelado = cancelado
                )
            }
            if (r.isFailure) {
                Log.i(ETIQUETA, "Comprimir: el intento $intento fallo: ${r.exceptionOrNull()?.message}")
            }
            val tam = if (destino.exists()) destino.length() else 0L
            Log.i(ETIQUETA, "Comprimir: intento $intento con $bits bps dio $tam bytes")
            if (tam in 1 until entrada.length()) {
                val previo = mejor
                if (previo == null || tam < previo.length()) {
                    previo?.delete()
                    mejor = destino
                } else {
                    destino.delete()
                }
                break
            }
            destino.delete()
            bits = (bits * 0.5).toLong().coerceAtLeast(80_000L)
        }

        val fin = mejor ?: throw IllegalStateException("el video ya estaba comprimido, no se pudo bajar el peso")
        salida.delete()
        if (!fin.renameTo(salida)) {
            fin.copyTo(salida, overwrite = true)
            fin.delete()
        }
        progreso(100)
        Log.i(ETIQUETA, "Comprimir: listo ${entrada.length()} -> ${salida.length()} bytes")
        salida
    }

    /**
     * Una pasada de compresion con un bitrate fijo. Escribe en [salida].
     */
    private fun unaPasada(
        entrada: File,
        salida: File,
        ancho: Int,
        alto: Int,
        bitrateBps: Long,
        fps: Int,
        progreso: (Int) -> Unit,
        cancelado: () -> Boolean
    ) {
        val (_, _, duracionMs) = medir(entrada)

        val extractor = MediaExtractor()
        extractor.setDataSource(entrada.absolutePath)
        var pistaVideo = -1
        var pistaAudio = -1
        var formatoVideo: MediaFormat? = null
        var formatoAudio: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") && pistaVideo < 0) {
                pistaVideo = i; formatoVideo = f
            } else if (mime.startsWith("audio/") && pistaAudio < 0) {
                pistaAudio = i; formatoAudio = f
            }
        }
        require(pistaVideo >= 0 && formatoVideo != null) { "el archivo no tiene video" }

        val mimeEntrada = formatoVideo.getString(MediaFormat.KEY_MIME)!!
        val decoder = MediaCodec.createDecoderByType(mimeEntrada)
        val encoder = MediaCodec.createEncoderByType("video/avc")

        val formatoSalida = MediaFormat.createVideoFormat("video/avc", ancho, alto).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps.toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            runCatching {
                setInteger(
                    MediaFormat.KEY_BITRATE_MODE,
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                )
            }
        }
        encoder.configure(formatoSalida, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val superficie = encoder.createInputSurface()
        decoder.configure(formatoVideo, superficie, null, 0)

        val muxer = MediaMuxer(salida.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var pistaSalidaVideo = -1
        var pistaSalidaAudio = -1
        var muxerArrancado = false

        val info = MediaCodec.BufferInfo()
        var ultimoProgreso = -1

        fun avanzar(us: Long) {
            if (duracionMs <= 0) return
            val p = ((us / 1000.0) / duracionMs * 100).toInt().coerceIn(0, 100)
            if (p != ultimoProgreso) { ultimoProgreso = p; progreso(p) }
        }

        try {
            decoder.start()
            encoder.start()
            extractor.selectTrack(pistaVideo)

            var entradaAgotada = false
            var decoderAgotado = false
            var encoderAgotado = false
            var finDeStream = false
            var finEnviado = false
            val arranque = System.currentTimeMillis()

            while (!encoderAgotado) {
                if (cancelado()) throw Cancelado()
                if (System.currentTimeMillis() - arranque > 15 * 60 * 1000) {
                    throw IllegalStateException("la compresion tardo demasiado")
                }

                // 1) Alimentar el decodificador
                if (!entradaAgotada && !decoderAgotado) {
                    val idx = decoder.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val buffer = decoder.getInputBuffer(idx)!!
                        val tam = extractor.readSampleData(buffer, 0)
                        if (tam < 0) {
                            decoder.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            entradaAgotada = true
                        } else {
                            val tiempo = extractor.sampleTime
                            decoder.queueInputBuffer(idx, 0, tam, tiempo, 0)
                            extractor.advance()
                            avanzar(tiempo)
                        }
                    }
                }

                // 2) Sacar del decodificador (va a la superficie del codificador)
                if (!decoderAgotado) {
                    when (val out = decoder.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {}
                        else -> if (out >= 0) {
                            val fin = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            decoder.releaseOutputBuffer(out, true)
                            if (fin) decoderAgotado = true
                        }
                    }
                }

                // Cuando el decodificador termina hay que avisarle al codificador, o se queda
                // esperando frames para siempre y la compresion nunca cierra.
                if (decoderAgotado && !finEnviado) {
                    runCatching { encoder.signalEndOfInputStream() }
                    finEnviado = true
                }

                // 3) Sacar del codificador y escribir
                when (val out = encoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> {}
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        pistaSalidaVideo = muxer.addTrack(encoder.outputFormat)
                        if (pistaAudio >= 0 && formatoAudio != null) {
                            pistaSalidaAudio = muxer.addTrack(formatoAudio)
                        }
                        muxer.start()
                        muxerArrancado = true
                    }
                    else -> if (out >= 0) {
                        val buffer = encoder.getOutputBuffer(out)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            info.size = 0
                        }
                        if (info.size > 0 && muxerArrancado) {
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            muxer.writeSampleData(pistaSalidaVideo, buffer, info)
                        }
                        encoder.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            encoderAgotado = true
                            finDeStream = true
                        }
                    }
                }
            }
            check(finDeStream || muxerArrancado) { "no se pudo comprimir" }

            // 4) Copiar el audio sin recodificar
            if (pistaAudio >= 0 && pistaSalidaAudio >= 0) {
                extractor.unselectTrack(pistaVideo)
                extractor.selectTrack(pistaAudio)
                val buf = ByteBuffer.allocate(256 * 1024)
                while (true) {
                    if (cancelado()) throw Cancelado()
                    val tam = extractor.readSampleData(buf, 0)
                    if (tam < 0) break
                    info.offset = 0
                    info.size = tam
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    muxer.writeSampleData(pistaSalidaAudio, buf, info)
                    extractor.advance()
                }
            }
        } finally {
            runCatching { if (muxerArrancado) muxer.stop() }
            runCatching { muxer.release() }
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { extractor.release() }
            runCatching { superficie.release() }
        }
    }
}
