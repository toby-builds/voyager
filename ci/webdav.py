#!/usr/bin/env python3
"""Servidor WebDAV minimo para la prueba de subida.

Solo lo que usa el gestor: PROPFIND (listar), MKCOL (crear carpeta), PUT (subir),
GET (leer) y DELETE. Guarda todo bajo una carpeta temporal.
"""
import hashlib
import os
import sys
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

RAIZ = sys.argv[1] if len(sys.argv) > 1 else "/tmp/webdav"
PUERTO = int(sys.argv[2]) if len(sys.argv) > 2 else 8080
os.makedirs(RAIZ, exist_ok=True)


def ruta_de(url):
    limpio = urllib.parse.unquote(urllib.parse.urlparse(url).path)
    limpio = os.path.normpath(limpio)
    if limpio in ("/", ""):
        return RAIZ
    return os.path.join(RAIZ, limpio.lstrip("/"))


class Manejador(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, formato, *args):
        sys.stderr.write("webdav: " + formato % args + "\n")

    def _propfind(self):
        destino = ruta_de(self.path)
        if not os.path.exists(destino):
            self.send_error(404)
            return
        entradas = [destino]
        if os.path.isdir(destino):
            for nombre in sorted(os.listdir(destino)):
                entradas.append(os.path.join(destino, nombre))
        partes = []
        for entrada in entradas:
            es_dir = os.path.isdir(entrada)
            rel = "/" + os.path.relpath(entrada, RAIZ).replace(os.sep, "/")
            if rel == "/.":
                rel = "/"
            tam = 0 if es_dir else os.path.getsize(entrada)
            partes.append(
                "<d:response><d:href>%s</d:href><d:propstat><d:prop>"
                "<d:displayname>%s</d:displayname>"
                "<d:getcontentlength>%d</d:getcontentlength>"
                "<d:resourcetype>%s</d:resourcetype>"
                "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
                % (
                    urllib.parse.quote(rel),
                    os.path.basename(entrada) or "/",
                    tam,
                    "<d:collection/>" if es_dir else "",
                )
            )
        cuerpo = (
            '<?xml version="1.0" encoding="utf-8"?>'
            '<d:multistatus xmlns:d="DAV:">' + "".join(partes) + "</d:multistatus>"
        ).encode("utf-8")
        self.send_response(207)
        self.send_header("Content-Type", "application/xml; charset=utf-8")
        self.send_header("Content-Length", str(len(cuerpo)))
        self.end_headers()
        self.wfile.write(cuerpo)

    def do_PROPFIND(self):
        self._propfind()

    def do_MKCOL(self):
        destino = ruta_de(self.path)
        if os.path.exists(destino):
            self.send_error(405)
            return
        try:
            os.makedirs(destino)
        except OSError:
            self.send_error(409)
            return
        self.send_response(201)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_PUT(self):
        destino = ruta_de(self.path)
        os.makedirs(os.path.dirname(destino), exist_ok=True)
        largo = int(self.headers.get("Content-Length") or 0)
        resumen = hashlib.sha256()
        recibido = 0
        with open(destino, "wb") as salida:
            while recibido < largo:
                trozo = self.rfile.read(min(1 << 20, largo - recibido))
                if not trozo:
                    break
                salida.write(trozo)
                resumen.update(trozo)
                recibido += len(trozo)
        with open(destino + ".sha256", "w", encoding="utf-8") as nota:
            nota.write(resumen.hexdigest() + "\n")
        sys.stderr.write("webdav: PUT %s %d bytes %s\n" % (destino, recibido, resumen.hexdigest()))
        self.send_response(201)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_GET(self):
        destino = ruta_de(self.path)
        if not os.path.isfile(destino):
            self.send_error(404)
            return
        with open(destino, "rb") as entrada:
            datos = entrada.read()
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(len(datos)))
        self.end_headers()
        self.wfile.write(datos)

    def do_DELETE(self):
        destino = ruta_de(self.path)
        if not os.path.exists(destino):
            self.send_error(404)
            return
        if os.path.isdir(destino):
            import shutil

            shutil.rmtree(destino)
        else:
            os.remove(destino)
        self.send_response(204)
        self.send_header("Content-Length", "0")
        self.end_headers()


if __name__ == "__main__":
    servidor = ThreadingHTTPServer(("0.0.0.0", PUERTO), Manejador)
    sys.stderr.write("webdav: escuchando en %d, raiz %s\n" % (PUERTO, RAIZ))
    servidor.serve_forever()
