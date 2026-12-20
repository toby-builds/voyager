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
adb shell mkdir -p "/sdcard/toby de prueba" || true

timeout 120 adb shell am start -n com.voyagerfiles/.app.MainActivity || true
sleep 12
adb exec-out screencap -p > "$dest/pantalla-explorar.png" || true
# Prueba de punta a punta de la cola: se manda una orden real y se espera el recibo.
set +x
if [ -n "${COLA_DEVICE_KEY:-}" ]; then
  orden_id="prueba-punta-a-punta-$(date +%s)"
  cuerpo=$(python3 -c '
import json, sys
print(json.dumps({"id": sys.argv[1], "tipo": "crear_carpeta",
                  "ruta": "/storage/emulated/0/Prueba Instinct",
                  "confirmado": True}))
' "$orden_id")
  codigo=$(curl -s -o /dev/null -w '%{http_code}' -X POST \
    -H "x-clave: $COLA_DEVICE_KEY" -H 'content-type: application/json' \
    --data "$cuerpo" https://archivos-cola.cesarronier.workers.dev/orden)
  echo "orden enviada: $orden_id (codigo $codigo)"
  encontrado="no"
  for intento in $(seq 1 12); do
    sleep 5
    recibos=$(curl -s -H "x-clave: $COLA_DEVICE_KEY" \
      https://archivos-cola.cesarronier.workers.dev/recibos)
    if echo "$recibos" | grep -q "$orden_id"; then encontrado="si"; break; fi
  done
  echo "recibo de la orden: $encontrado"
  echo "$recibos" > "$dest/recibos.json" || true
  if [ "$encontrado" != "si" ]; then
    echo "LA COLA NO DEVOLVIO RECIBO DE LA ORDEN DE PRUEBA"
    exit 1
  fi
fi
set -ex

adb logcat -d -v threadtime > "$dest/logcat.txt" || true
ls -l "$dest"/pantalla-*.png || true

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
