#!/usr/bin/env bash
# Prueba de la orden "subir": el telefono manda archivos a un servidor WebDAV de verdad
# (levantado aqui mismo, en 10.0.2.2) y se comprueba, archivo por archivo, que llegan
# completos y con la misma huella sha256.
# Todo lo que produce va a RUNNER_TEMP/subir.
raiz="${GITHUB_WORKSPACE:-$(pwd)}"
cd "$raiz" || true
dest="${RUNNER_TEMP:-/tmp}/subir"
mkdir -p "$dest"
log="$dest/subir.txt"
: > "$log"
exec >> "$log" 2>&1
set -ex

COLA="https://archivos-cola2.cesarronier.workers.dev"
CLAVE_ADMIN="${COLA_ADMIN_KEY:-prueba-admin-cola2}"
CARPETA_SERVIDOR=/tmp/webdav
mkdir -p "$CARPETA_SERVIDOR"

python3 ci/webdav.py "$CARPETA_SERVIDOR" 8080 &
SERVIDOR=$!
sleep 2
curl -s -o /dev/null -w "webdav responde: %{http_code}\n" -X PROPFIND http://127.0.0.1:8080/ || true

# La conexion de prueba se siembra con este archivo: el emulador llega al equipo por 10.0.2.2.
cat > "$dest/conexion.json" <<'JSON'
{"nombre":"Prueba","host":"10.0.2.2","puerto":8080,"tls":false,"usuario":"","clave":"","ruta":"/prueba"}
JSON
adb push "$dest/conexion.json" /storage/emulated/0/InstintoPruebaConexion.json

# Dos archivos: uno pequeno y uno grande (120 MB), que es el caso de los APK.
adb shell mkdir -p /storage/emulated/0/InstintoPrueba
adb shell "dd if=/dev/zero of=/storage/emulated/0/InstintoPrueba/pequeno.bin bs=1048576 count=1 2>/dev/null"
adb shell "dd if=/dev/zero of=/storage/emulated/0/InstintoPrueba/grande.bin bs=1048576 count=120 2>/dev/null"
pequeno_sha=$(adb shell sha256sum /storage/emulated/0/InstintoPrueba/pequeno.bin | awk '{print $1}' | tr -d '\r')
grande_sha=$(adb shell sha256sum /storage/emulated/0/InstintoPrueba/grande.bin | awk '{print $1}' | tr -d '\r')
echo "pequeno sha256=$pequeno_sha"
echo "grande sha256=$grande_sha"

# Se abre la app para que siembre la conexion de prueba.
adb shell am force-stop com.voyagerfiles || true
adb shell am start -n com.voyagerfiles/.app.MainActivity || true
sleep 8

# La orden, ya confirmada, para el aparato emulador.
cuerpo=$(cat <<JSON
{"tipo":"subir","reglas":[{"que":"confirmado"}],"confirmado":true,"dispositivo":"emulador",
 "nota":"prueba de subida",
 "parametros":{"conexion":"Prueba","carpeta":"subidos",
   "origenes":["/storage/emulated/0/InstintoPrueba/pequeno.bin","/storage/emulated/0/InstintoPrueba/grande.bin"]}}
JSON
)
resp=$(curl -s -X POST -H "x-clave: $CLAVE_ADMIN" -H 'content-type: application/json' --data "$cuerpo" "$COLA/orden")
echo "orden creada: $resp"
id=$(printf '%s' "$resp" | python3 -c 'import json,sys; print(json.load(sys.stdin)["orden"]["id"])' 2>/dev/null || echo "")
if [ -z "$id" ]; then echo "SUBIR: no se pudo crear la orden"; exit 1; fi

# Se despierta la app otra vez para que consulte la cola ya con la orden puesta.
adb shell am force-stop com.voyagerfiles || true
adb shell am start -n com.voyagerfiles/.app.MainActivity || true

# Tope de 4 minutos, consultando cada 15 segundos: si el recibo llega en 40 segundos,
# la prueba sigue en 40 segundos y no espera de mas.
estado=""
for i in $(seq 1 16); do
  sleep 15
  recibo=$(curl -s -H "x-clave: $CLAVE_ADMIN" "$COLA/recibo?id=$id")
  estado=$(printf '%s' "$recibo" | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d.get("estado",""))' 2>/dev/null || echo "")
  echo "vuelta $i estado=$estado"
  case "$estado" in
    hecha|rechazada|necesita_permiso|necesita_confirmacion) break ;;
  esac
done
echo "== recibo final"
echo "$recibo" | head -c 3000
echo

adb logcat -d -s Gestor:I | tail -40 || true
adb shell screencap -p /sdcard/subir.png || true
adb pull /sdcard/subir.png "$dest/subir.png" || true

# Comprobacion en el servidor: los dos archivos tienen que estar y con la misma huella.
pequeno_ok=no
grande_ok=no
if [ -f "$CARPETA_SERVIDOR/prueba/subidos/pequeno.bin.sha256" ]; then
  [ "$(cat "$CARPETA_SERVIDOR/prueba/subidos/pequeno.bin.sha256" | tr -d '\n')" = "$pequeno_sha" ] && pequeno_ok=si
fi
if [ -f "$CARPETA_SERVIDOR/prueba/subidos/grande.bin.sha256" ]; then
  [ "$(cat "$CARPETA_SERVIDOR/prueba/subidos/grande.bin.sha256" | tr -d '\n')" = "$grande_sha" ] && grande_ok=si
fi
echo "SUBIR: pequeno=$pequeno_ok grande=$grande_ok estado=$estado"
kill $SERVIDOR 2>/dev/null || true

if [ "$pequeno_ok" = "si" ] && [ "$grande_ok" = "si" ]; then
  echo "SUBIR: bien, los dos archivos llegaron completos"
  exit 0
fi
echo "SUBIR: fallo"
exit 1
