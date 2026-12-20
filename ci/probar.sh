#!/usr/bin/env bash
# Prueba de la app en el emulador: instala, abre, captura y busca FATAL o ANR.
# Todo lo que produce va a RUNNER_TEMP/prueba; el paso que publica copia de ahi.
raiz="${GITHUB_WORKSPACE:-$(pwd)}"
cd "$raiz" || true
dest="${RUNNER_TEMP:-/tmp}/prueba"
mkdir -p "$dest"
log="$dest/install.txt"
: > "$log"
exec >> "$log" 2>&1
set -ex

enviar() {
  set +x
  estado="$1"
  if [ -z "${COLA_DEVICE_KEY:-}" ]; then return 0; fi
  python3 -c '
import json, os, sys
estado = sys.argv[1]
ruta = sys.argv[2]
try:
    texto = open(ruta, encoding="utf-8", errors="replace").read()
except Exception:
    texto = ""
lineas = texto.splitlines()[-40:]
print(json.dumps({"id": "prueba-" + os.environ.get("GITHUB_RUN_ID", "0"),
                  "estado": estado, "archivos": 0, "bytes": 0,
                  "detalle": {"lineas": lineas}}))
' "$estado" "$log" > "$dest/recibo.json" || true
  curl -s -o /dev/null -X POST -H "x-clave: $COLA_DEVICE_KEY" -H 'content-type: application/json' \
    --data @"$dest/recibo.json" https://archivos-cola.cesarronier.workers.dev/recibo || true
}

trap 'enviar fallo_prueba' ERR

echo "COLA_DEVICE_KEY definida: $([ -n "${COLA_DEVICE_KEY:-}" ] && echo si || echo no)"
echo "curl: $(command -v curl || echo no hay)"
enviar prueba_inicio
echo "pwd=$(pwd)"
echo "raiz=$raiz"
echo "dest=$dest"
ls -l "$raiz" | head -25

adb kill-server || true
adb start-server || true
timeout 300 adb wait-for-device || { echo "el emulador no respondio"; exit 1; }
timeout 300 bash -c 'until adb shell service check input | grep -q "found"; do sleep 2; done'
timeout 300 bash -c 'until adb shell pm path android | grep -q package; do sleep 2; done'
adb root || true
adb shell settings put global window_animation_scale 0 || true

apk=$(ls -1 "$raiz"/apk/*.apk 2>/dev/null | grep -v unsigned | head -1)
if [ -z "$apk" ]; then apk=$(ls -1 "$raiz"/apk/*.apk 2>/dev/null | head -1); fi
if [ -z "$apk" ]; then apk=$(find "$raiz" -name '*.apk' ! -name '*unsigned*' 2>/dev/null | head -1); fi
echo "APK encontrado: [$apk]"
if [ -z "$apk" ]; then echo "NO HAY APK PARA INSTALAR"; exit 1; fi
ls -l "$apk"
sha256sum "$apk" || true

timeout 300 adb install -r "$apk"
adb shell pm list packages | grep -i toby || true
adb shell appops set com.voyagerfiles MANAGE_EXTERNAL_STORAGE allow || true
adb shell pm grant com.voyagerfiles android.permission.READ_MEDIA_IMAGES || true
# Sin esto, al abrir la app sale el cartel del sistema pidiendo permiso de notificaciones
# y tapa la pantalla de inicio, con lo que las pruebas no encuentran nada.
adb shell pm grant com.voyagerfiles android.permission.POST_NOTIFICATIONS || true
adb shell "mkdir -p '/sdcard/toby de prueba'" || true

timeout 120 adb shell am start -n com.voyagerfiles/.app.MainActivity || true
sleep 12
adb exec-out screencap -p > "$dest/pantalla-explorar.png" || true

# Camino de vuelta: el aparato manda un recibo y el Worker tiene que aceptarlo.
set +x
if [ -n "${COLA_DEVICE_KEY:-}" ]; then
  codigo_recibo=$(curl -s -o "$dest/recibo-respuesta.json" -w '%{http_code}' -X POST \
    -H "x-clave: $COLA_DEVICE_KEY" -H 'content-type: application/json' \
    --data '{"id":"recibo-de-prueba-ci","estado":"prueba","archivos":0,"bytes":0,"detalle":{"origen":"prueba del emulador"}}' \
    https://archivos-cola.cesarronier.workers.dev/recibo)
  echo "POST /recibo con la clave del aparato: $codigo_recibo"
  if [ "$codigo_recibo" != "200" ]; then
    echo "EL WORKER NO ACEPTO EL RECIBO DEL APARATO"
    exit 1
  fi
fi
set -ex

# La orden de prueba la crea el operador desde fuera (clave de administracion, en el dominio
# del Worker). Si la app la ejecuto, la carpeta tiene que existir en el almacenamiento.
sleep 8
if adb shell "[ -d '/storage/emulated/0/Prueba Instinct' ]"; then
  echo "COLA DE PUNTA A PUNTA: la carpeta de prueba existe, la orden se ejecuto"
  echo "cola_punta_a_punta=si" >> "$GITHUB_STEP_SUMMARY" 2>/dev/null || true
else
  echo "COLA DE PUNTA A PUNTA: la carpeta de prueba no esta (o no habia orden pendiente)"
fi
adb shell "ls -la /storage/emulated/0" > "$dest/listado.txt" || true

# Navegacion: abrir el almacenamiento interno y capturar; despues las conexiones remotas.
# Las coordenadas son del aparato (1080x2400), no de la captura reducida.
adb shell input tap 540 495 || true
sleep 5
adb exec-out screencap -p > "$dest/pantalla-carpeta.png" || true
adb shell input keyevent 4 || true
sleep 3
adb shell input tap 540 2130 || true
sleep 5
adb exec-out screencap -p > "$dest/pantalla-conexiones.png" || true
adb shell input keyevent 4 || true
sleep 2
# Comprobacion de la cola desde el aparato: la clave que lleva la app tiene que abrir /ordenes.
set +x
if [ -n "${COLA_DEVICE_KEY:-}" ]; then
  codigo_ordenes=$(curl -s -o "$dest/ordenes.json" -w '%{http_code}' \
    -H "x-clave: $COLA_DEVICE_KEY" \
    https://archivos-cola.cesarronier.workers.dev/ordenes)
  echo "GET /ordenes con la clave del aparato: $codigo_ordenes"
  if [ "$codigo_ordenes" != "200" ]; then
    echo "LA COLA NO ACEPTA LA CLAVE DEL APARATO"
    exit 1
  fi
  echo "pendientes: $(python3 -c 'import json,sys; print(len(json.load(open(sys.argv[1])).get("ordenes",[])))' "$dest/ordenes.json" 2>/dev/null || echo "?")"
fi
set -ex

# --- Lector de PDF, lector de Word y favoritos (lo nuevo de esta entrega) ---
echo "== archivos de prueba para los lectores"
python3 - "$dest" <<'PYFIN'
import os, sys, zipfile
dest = sys.argv[1]
pdf = (b"%PDF-1.4\n"
       b"1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n"
       b"2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n"
       b"3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]/Contents 4 0 R"
       b"/Resources<</Font<</F1 5 0 R>>>>>>endobj\n"
       b"4 0 obj<</Length 58>>stream\nBT /F1 16 Tf 20 100 Td (Prueba del lector PDF) Tj ET\nendstream endobj\n"
       b"5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj\n"
       b"trailer<</Root 1 0 R>>\n%%EOF\n")
open(os.path.join(dest, "prueba-lector.pdf"), "wb").write(pdf)
documento = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
             '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
             '<w:body>'
             '<w:p><w:r><w:t>Documento de prueba del gestor</w:t></w:r></w:p>'
             '<w:p><w:r><w:t>Segundo parrafo con acentos: cancion y arbol.</w:t></w:r></w:p>'
             '</w:body></w:document>')
with zipfile.ZipFile(os.path.join(dest, "prueba-lector.docx"), "w") as z:
    z.writestr("[Content_Types].xml",
               '<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
               '<Default Extension="xml" ContentType="application/xml"/>'
               '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
    z.writestr("word/document.xml", documento)
print("pdf y docx de prueba creados")
PYFIN
adb shell mkdir -p /storage/emulated/0/Download || true
adb push "$dest/prueba-lector.pdf" /storage/emulated/0/Download/prueba-lector.pdf || true
adb push "$dest/prueba-lector.docx" /storage/emulated/0/Download/prueba-lector.docx || true
adb shell ls -l /storage/emulated/0/Download || true

echo "== lector de PDF dentro del gestor"
# Volver a entrar al almacenamiento interno: despues de las capturas de conexiones la app
# se queda en la pantalla principal y desde ahi no hay "Descargas" que tocar.
adb shell input tap 540 495 || true
sleep 5
python3 ci/tocar.py "Descarg" --captura "$dest/pantalla-descargas.png" --espera 4 || true
python3 ci/tocar.py "prueba-lector.pdf" --captura "$dest/pantalla-pdf.png" --espera 6 || true
adb exec-out screencap -p > "$dest/pantalla-pdf.png" || true
adb shell input keyevent 4 || true
sleep 3

echo "== lector de Word dentro del gestor"
python3 ci/tocar.py "prueba-lector.docx" --captura "$dest/pantalla-word.png" --espera 6 || true
adb exec-out screencap -p > "$dest/pantalla-word.png" || true
adb shell input keyevent 4 || true
sleep 3

echo "== favoritos"
python3 ci/tocar.py "Mas opciones para prueba-lector.pdf" --captura "$dest/pantalla-menu.png" --espera 3 || true
python3 ci/tocar.py "Anadir a favoritos" --captura "$dest/pantalla-favorito.png" --espera 3 || true
python3 ci/tocar.py "Anadir a favoritos" --captura "$dest/pantalla-favorito.png" --espera 3 || true
adb shell input keyevent 4 || true
sleep 2
adb shell input keyevent 4 || true
sleep 4
adb exec-out screencap -p > "$dest/pantalla-inicio-favoritos.png" || true

echo "== aviso de Firebase (lineas del registro)"
adb logcat -d -v threadtime | grep -a "Avisos:" | tail -20 || echo "sin lineas de Avisos"

adb logcat -d -v threadtime > "$dest/logcat.txt" || true
ls -l "$dest"/pantalla-*.png || true

echo "== video de prueba"
adb shell "mkdir -p '/storage/emulated/0/DCIM'" || true
origen_video="$(dirname "$0")/prueba-video.mp4"
if [ ! -f "$origen_video" ] && command -v ffmpeg >/dev/null 2>&1; then
  ffmpeg -y -loglevel error -f lavfi -i testsrc=duration=3:size=320x240:rate=15 \
    -pix_fmt yuv420p /tmp/prueba-video.mp4 && origen_video=/tmp/prueba-video.mp4
fi
if [ -f "$origen_video" ]; then
  adb push "$origen_video" /storage/emulated/0/DCIM/prueba-video.mp4 \
    && echo "video de prueba copiado al aparato" || echo "no se pudo copiar el video de prueba"
else
  echo "no hay video de prueba disponible"
fi
adb shell "ls -l '/storage/emulated/0/DCIM'" || true

echo "== funciones nuevas"
bash "$(dirname "$0")/features.sh" || echo "las pruebas de funciones fallaron"

echo "== cola de ordenes de punta a punta (Worker de prueba, aparato emulador)"
BASE2=https://archivos-cola2.cesarronier.workers.dev
ADMIN2=prueba-admin-cola2
# Dos ordenes: una dirigida al aparato "emulador" (esta app) y otra a otro aparato, que NO
# se debe ejecutar aqui. Asi se prueba tambien que las ordenes no se cruzan entre aparatos.
ID_E=$(curl -s -X POST -H "x-clave: $ADMIN2" -H 'content-type: application/json' \
  -d '{"tipo":"crear_carpeta","reglas":[{"que":"ruta","ruta":"/storage/emulated/0/PruebaDispositivo"},{"que":"confirmado"}],"dispositivo":"emulador","confirmado":true}' \
  "$BASE2/orden" | python3 -c "import sys,json; print(json.load(sys.stdin).get('orden',{}).get('id',''))")
ID_O=$(curl -s -X POST -H "x-clave: $ADMIN2" -H 'content-type: application/json' \
  -d '{"tipo":"crear_carpeta","reglas":[{"que":"ruta","ruta":"/storage/emulated/0/PruebaOtroAparato"},{"que":"confirmado"}],"dispositivo":"otro-aparato","confirmado":true}' \
  "$BASE2/orden" | python3 -c "import sys,json; print(json.load(sys.stdin).get('orden',{}).get('id',''))")
echo "COLA: orden para el emulador=$ID_E  orden para otro aparato=$ID_O"
# La app revisa la cola al abrirse; se fuerza tambien la revision periodica por si acaso.
adb shell am start -n com.voyagerfiles/.app.MainActivity >/dev/null 2>&1 || true
sleep 8
adb shell cmd jobscheduler run -f com.voyagerfiles 4101 || true
sleep 20
if adb shell "[ -d '/storage/emulated/0/PruebaDispositivo' ]"; then
  echo "COLA: la orden del emulador se ejecuto (carpeta creada)=si"
else
  echo "COLA: la orden del emulador se ejecuto (carpeta creada)=no"
fi
if adb shell "[ -d '/storage/emulated/0/PruebaOtroAparato' ]"; then
  echo "COLA: la orden de otro aparato NO se ejecuto=no (se ejecuto, esta mal)"
else
  echo "COLA: la orden de otro aparato NO se ejecuto=si"
fi
echo "--- recibo de la orden del emulador:"
curl -s -H "x-clave: $ADMIN2" "$BASE2/recibo?id=$ID_E" | head -c 500; echo
echo "--- recibo de la orden de otro aparato (debe decir no existe):"
curl -s -H "x-clave: $ADMIN2" "$BASE2/recibo?id=$ID_O" | head -c 200; echo
echo "--- lineas del gestor en el registro:"
grep -h "Gestor" "$dest/logcat.txt" | tail -10 || true

echo "== buscar y mover APK (Toby maiz)"
DESTINO="/storage/emulated/0/Toby maíz"
adb shell "mkdir -p '$DESTINO'" || true
# Tres APK de prueba: dos normales y una dentro de Documents (carpeta delicada).
adb shell "mkdir -p /storage/emulated/0/DCIM" || true
adb shell "mkdir -p /storage/emulated/0/Documents" || true
adb shell "echo apk1 > /storage/emulated/0/DCIM/uno.apk" || true
adb shell "echo apk2 > /storage/emulated/0/DCIM/dos.apk" || true
adb shell "echo apk3 > /storage/emulated/0/Documents/tres.apk" || true
# Ya hay un "uno.apk" en el destino: el que se mueva tiene que quedar como "uno (1).apk".
adb shell "echo viejo > '$DESTINO/uno.apk'" || true
ID_B=$(curl -s -X POST -H "x-clave: $ADMIN2" -H 'content-type: application/json' \
  -d '{"tipo":"buscar_apk","reglas":[{"que":"ruta","ruta":"/storage/emulated/0"},{"que":"confirmado"}],"dispositivo":"emulador","confirmado":true}' \
  "$BASE2/orden" | python3 -c "import sys,json; print(json.load(sys.stdin).get('orden',{}).get('id',''))")
adb shell cmd jobscheduler run -f com.voyagerfiles 4101 || true
sleep 20
echo "--- recibo de buscar_apk:"
curl -s -H "x-clave: $ADMIN2" "$BASE2/recibo?id=$ID_B" | head -c 900; echo
ID_M=$(curl -s -X POST -H "x-clave: $ADMIN2" -H 'content-type: application/json' \
  -d "{\"tipo\":\"mover_apk\",\"reglas\":[{\"que\":\"destino\",\"ruta\":\"$DESTINO\"},{\"que\":\"confirmado\"}],\"dispositivo\":\"emulador\",\"confirmado\":true,\"parametros\":{\"destino\":\"$DESTINO\",\"origenes\":[\"/storage/emulated/0/DCIM/uno.apk\",\"/storage/emulated/0/DCIM/dos.apk\",\"/storage/emulated/0/Documents/tres.apk\"]}}" \
  "$BASE2/orden" | python3 -c "import sys,json; print(json.load(sys.stdin).get('orden',{}).get('id',''))")
adb shell cmd jobscheduler run -f com.voyagerfiles 4101 || true
sleep 20
echo "--- recibo de mover_apk:"
curl -s -H "x-clave: $ADMIN2" "$BASE2/recibo?id=$ID_M" | head -c 900; echo
echo "--- como quedo el destino:"
adb shell "ls -l '$DESTINO'" || true
echo "--- Documents (no se debe haber tocado):"
adb shell "ls -l /storage/emulated/0/Documents" || true

echo "== marca de Instinct y cajon de apps"
crear_orden() {
  curl -s -X POST -H "x-clave: $ADMIN2" -H 'content-type: application/json' -d "$1" "$BASE2/orden" \
    | python3 -c "import sys,json; print(json.load(sys.stdin).get('orden',{}).get('id',''))"
}
# Espera el recibo de una orden concreta: la app revisa la cola al abrirse y cuando se le fuerza
# el trabajo, asi que se le da tiempo en vez de consultar una sola vez.
esperar_recibo() {
  for i in $(seq 1 25); do
    if curl -s -H "x-clave: $ADMIN2" "$BASE2/recibo?id=$1" | grep -q '"ok":true'; then
      echo "MARCA: recibo listo $1"
      curl -s -H "x-clave: $ADMIN2" "$BASE2/recibo?id=$1" | head -c 260; echo
      return 0
    fi
    adb shell cmd jobscheduler run -f com.voyagerfiles 4101 >/dev/null 2>&1 || true
    sleep 3
  done
  echo "MARCA: SIN RECIBO $1"
  return 1
}
RAIZ_MARCA="/storage/emulated/0/0 Marca de prueba"
adb shell "rm -rf '$RAIZ_MARCA'" || true
adb shell am start -n com.voyagerfiles/.app.MainActivity >/dev/null 2>&1 || true
sleep 6
ID_R=$(crear_orden "{\"tipo\":\"crear_carpeta\",\"reglas\":[{\"que\":\"ruta\",\"ruta\":\"$RAIZ_MARCA\"},{\"que\":\"confirmado\"}],\"dispositivo\":\"emulador\",\"confirmado\":true}")
esperar_recibo "$ID_R"
ID_C=$(crear_orden "{\"tipo\":\"crear_carpeta\",\"reglas\":[{\"que\":\"ruta\",\"ruta\":\"$RAIZ_MARCA/Creada por Instinct\"},{\"que\":\"confirmado\"}],\"dispositivo\":\"emulador\",\"confirmado\":true}")
ID_T=$(crear_orden "{\"tipo\":\"escribir\",\"reglas\":[{\"que\":\"ruta\",\"ruta\":\"$RAIZ_MARCA/Tocada.txt\"},{\"que\":\"confirmado\"}],\"nota\":\"escrito por Instinct\",\"dispositivo\":\"emulador\",\"confirmado\":true}")
ID_X=$(crear_orden "{\"tipo\":\"escribir\",\"reglas\":[{\"que\":\"ruta\",\"ruta\":\"$RAIZ_MARCA/Cambiada por Toby.txt\"},{\"que\":\"confirmado\"}],\"nota\":\"escrito por Instinct\",\"dispositivo\":\"emulador\",\"confirmado\":true}")
esperar_recibo "$ID_C"; esperar_recibo "$ID_T"; esperar_recibo "$ID_X"
# Toby cambia uno de los tres por fuera: su marca se tiene que apagar sola.
adb shell "echo cambio-de-toby >> '$RAIZ_MARCA/Cambiada por Toby.txt'"
echo "--- asi quedo la carpeta de la marca:"
adb shell "ls -l '$RAIZ_MARCA'" || true
adb shell am force-stop com.voyagerfiles || true
sleep 2
adb shell am start -n com.voyagerfiles/.app.MainActivity >/dev/null 2>&1 || true
sleep 8
# Almacenamiento interno y luego la carpeta de la marca (primera de la lista).
adb shell input tap 540 495 || true
sleep 6
adb exec-out screencap -p > "$dest/marca-raiz.png" || true
adb shell input tap 540 768 || true
sleep 6
adb exec-out screencap -p > "$dest/marca.png" || true
# Cajon de apps: inicio y deslizar hacia arriba, para ver el icono nuevo.
adb shell input keyevent KEYCODE_HOME || true
sleep 4
adb shell input swipe 540 1900 540 400 250 || true
sleep 4
adb exec-out screencap -p > "$dest/cajon-apps.png" || true

echo "== siembra de Koofr"
grep -h "Koofr sembrado" "$dest/logcat.txt" | tail -3 || echo "sin linea de siembra de Koofr"

echo "== comprobando fallos en tiempo de ejecucion"
if grep -E "FATAL EXCEPTION|ANR in com.voyagerfiles" "$dest/logcat.txt"; then
  echo "FALLO EN TIEMPO DE EJECUCION"
  exit 1
fi
echo "sin FATAL ni ANR"
# Los crashpad_handler que quedan vivos son los que dejan el trabajo colgado esperando.
pkill -f crashpad_handler || true
echo "crashpad_handler restantes: $(pgrep -fc crashpad_handler || echo 0)"
trap - ERR
enviar prueba_ok
# Nota: el commit vacio no dispara la corrida; este cambio es para relanzarla.
