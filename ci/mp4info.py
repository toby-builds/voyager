#!/usr/bin/env python3
"""Dice si un archivo es un MP4 que se puede reproducir: duracion, pistas y codec de video.

Uso: python3 mp4info.py archivo.mp4
Imprime una linea: "duracion=10.0 pistas=1 video=avc1" o "no_es_video".
Sale con codigo 0 si encontro una pista de video con duracion mayor que cero.
"""
import struct
import sys


def cajas(datos, inicio, fin):
    """Recorre las cajas de un rango y devuelve (tipo, desde, hasta) de cada una."""
    pos = inicio
    while pos + 8 <= fin:
        tam = struct.unpack(">I", datos[pos:pos + 4])[0]
        tipo = datos[pos + 4:pos + 8].decode("latin-1")
        cabecera = 8
        if tam == 1:
            if pos + 16 > fin:
                return
            tam = struct.unpack(">Q", datos[pos + 8:pos + 16])[0]
            cabecera = 16
        elif tam == 0:
            tam = fin - pos
        if tam < cabecera or pos + tam > fin:
            return
        yield tipo, pos + cabecera, pos + tam
        pos += tam


def buscar(datos, inicio, fin, ruta):
    for tipo, desde, hasta in cajas(datos, inicio, fin):
        if tipo == ruta[0]:
            if len(ruta) == 1:
                return desde, hasta
            encontrado = buscar(datos, desde, hasta, ruta[1:])
            if encontrado:
                return encontrado
    return None


def main():
    if len(sys.argv) < 2:
        print("no_es_video")
        return 2
    with open(sys.argv[1], "rb") as f:
        datos = f.read()
    if len(datos) < 16 or datos[4:8] != b"ftyp":
        print("no_es_video")
        return 1
    duracion = 0.0
    mvhd = buscar(datos, 0, len(datos), ["moov", "mvhd"])
    if mvhd:
        desde, _ = mvhd
        version = datos[desde]
        if version == 1:
            escala = struct.unpack(">I", datos[desde + 20:desde + 24])[0]
            unidades = struct.unpack(">Q", datos[desde + 24:desde + 32])[0]
        else:
            escala = struct.unpack(">I", datos[desde + 12:desde + 16])[0]
            unidades = struct.unpack(">I", datos[desde + 16:desde + 20])[0]
        if escala:
            duracion = unidades / escala
    pistas = 0
    codec = "?"
    moov = buscar(datos, 0, len(datos), ["moov"])
    if moov:
        for tipo, desde, hasta in cajas(datos, moov[0], moov[1]):
            if tipo == "trak":
                pistas += 1
                for tipo2, desde2, hasta2 in cajas(datos, desde, hasta):
                    if tipo2 == "mdia":
                        for tipo3, desde3, hasta3 in cajas(datos, desde2, hasta2):
                            if tipo3 == "minf":
                                for tipo4, desde4, hasta4 in cajas(datos, desde3, hasta3):
                                    if tipo4 == "stbl":
                                        for tipo5, desde5, _ in cajas(datos, desde4, hasta4):
                                            if tipo5 == "stsd":
                                                # 4 de version/flags + 4 de cantidad, y la muestra empieza con su tamano y su tipo
                                                codec = datos[desde5 + 12:desde5 + 16].decode("latin-1", "replace")
    print(f"duracion={duracion:.1f} pistas={pistas} video={codec}")
    return 0 if duracion > 0 and codec in ("avc1", "hvc1", "hev1", "mp4v") else 1


if __name__ == "__main__":
    sys.exit(main())
