#!/usr/bin/env python3
"""Ayudas para manejar la app desde el emulador con adb y uiautomator."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET


def adb(*args, timeout=60):
    return subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)


def dump():
    for _ in range(3):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        out = adb("shell", "cat", "/sdcard/ui.xml")
        if out.stdout and out.stdout.strip().startswith("<?xml"):
            try:
                return ET.fromstring(out.stdout)
            except ET.ParseError:
                pass
        time.sleep(1)
    return None


def nodos(root):
    return root.iter("node") if root is not None else []


def buscar(root, patron, exacto=False):
    for n in nodos(root):
        for clave in ("text", "content-desc"):
            valor = n.get(clave) or ""
            if not valor:
                continue
            if (valor == patron) if exacto else re.search(patron, valor, re.I):
                return n
    return None


def centro(n):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds") or "")
    if not m:
        return None
    x1, y1, x2, y2 = map(int, m.groups())
    return (x1 + x2) // 2, (y1 + y2) // 2


def tocar(n):
    p = centro(n)
    if not p:
        return False
    adb("shell", "input", "tap", str(p[0]), str(p[1]))
    return True


def mantener(n, ms=900):
    p = centro(n)
    if not p:
        return False
    adb("shell", "input", "swipe", str(p[0]), str(p[1]), str(p[0]), str(p[1]), str(ms))
    return True


def esperar(patron, segundos=15, exacto=False):
    fin = time.time() + segundos
    while time.time() < fin:
        n = buscar(dump(), patron, exacto)
        if n is not None:
            return n
        time.sleep(1)
    return None


def tocar_texto(patron, segundos=15, exacto=False):
    n = esperar(patron, segundos, exacto)
    if n is None:
        print(f"NO ENCONTRADO: {patron}")
        return False
    print(f"tocando: {patron}")
    return tocar(n)


def existe(patron, segundos=8):
    return esperar(patron, segundos) is not None


def texto(patron, segundos=8):
    n = esperar(patron, segundos)
    return (n.get("text") or n.get("content-desc") or "") if n is not None else ""


def captura(destino):
    salida = subprocess.run(["adb", "exec-out", "screencap", "-p"],
                            capture_output=True, timeout=120)
    with open(destino, "wb") as f:
        f.write(salida.stdout or b"")
    print(f"captura: {destino}")


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "dump"
    # El codigo de salida importa: las pruebas usan "if ui tocar ..." para saber si de
    # verdad encontro y toco lo que buscaba. Si siempre saliera 0, todo daria por bueno.
    if cmd == "existe":
        hay = existe(sys.argv[2])
        print("si" if hay else "no")
        sys.exit(0 if hay else 1)
    elif cmd == "tocar":
        hecho = tocar_texto(sys.argv[2])
        print("ok" if hecho else "fallo")
        sys.exit(0 if hecho else 1)
    elif cmd == "mantener":
        n = esperar(sys.argv[2])
        hecho = n is not None and mantener(n)
        print("ok" if hecho else "fallo")
        sys.exit(0 if hecho else 1)
    elif cmd == "captura":
        captura(sys.argv[2])
        print("ok")
        sys.exit(0)
    else:
        root = dump()
        for n in nodos(root):
            t = n.get("text") or n.get("content-desc")
            if t:
                print(t)
