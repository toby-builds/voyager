#!/usr/bin/env python3
"""Toca en el emulador el elemento cuyo texto o descripcion contenga lo pedido.

Uso: tocar.py "texto" [--captura archivo.png] [--espera segundos] [--xml archivo.xml]
Busca hasta tres veces (la pantalla puede tardar en pintarse). Devuelve 0 si toco.
"""
import re
import subprocess
import unicodedata
import sys
import time


def argumentos():
    texto = None
    captura = None
    espera = 2.0
    xml_destino = "/tmp/ventana.xml"
    args = sys.argv[1:]
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--captura":
            i += 1
            captura = args[i]
        elif a == "--espera":
            i += 1
            espera = float(args[i])
        elif a == "--xml":
            i += 1
            xml_destino = args[i]
        else:
            texto = a
        i += 1
    return texto, captura, espera, xml_destino


def volcar(destino):
    subprocess.run(["adb", "shell", "uiautomator", "dump", "/sdcard/ventana.xml"],
                   capture_output=True)
    salida = subprocess.run(["adb", "shell", "cat", "/sdcard/ventana.xml"],
                            capture_output=True).stdout.decode("utf-8", "replace")
    try:
        open(destino, "w", encoding="utf-8").write(salida)
    except Exception:
        pass
    return salida


def plano(texto):
    """Sin acentos y en minusculas, para que "anadir" encuentre "Añadir"."""
    sin = unicodedata.normalize("NFD", texto or "")
    return "".join(c for c in sin if unicodedata.category(c) != "Mn").lower()


def nodos(xml):
    for m in re.finditer(r"<node[^>]*>", xml):
        etiqueta = m.group(0)
        texto = re.search(r'text="([^"]*)"', etiqueta)
        desc = re.search(r'content-desc="([^"]*)"', etiqueta)
        caja = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', etiqueta)
        if not caja:
            continue
        yield (texto.group(1) if texto else "",
               desc.group(1) if desc else "",
               tuple(int(v) for v in caja.groups()))


def main():
    texto, captura, espera, xml_destino = argumentos()
    if not texto:
        print("falta el texto a buscar")
        return 2
    buscado = plano(texto)
    for intento in range(3):
        xml = volcar(xml_destino)
        for t, d, (x1, y1, x2, y2) in nodos(xml):
            if buscado in plano(t) or buscado in plano(d):
                x, y = (x1 + x2) // 2, (y1 + y2) // 2
                subprocess.run(["adb", "shell", "input", "tap", str(x), str(y)],
                               capture_output=True)
                print("tocado: %s en %d,%d" % (texto, x, y))
                time.sleep(espera)
                if captura:
                    with open(captura, "wb") as f:
                        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"],
                                               capture_output=True).stdout)
                return 0
        print("intento %d: no aparece %s" % (intento + 1, texto))
        time.sleep(2)
    if captura:
        with open(captura, "wb") as f:
            f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"],
                                   capture_output=True).stdout)
    print("NO ENCONTRADO: %s" % texto)
    return 1


if __name__ == "__main__":
    sys.exit(main())
