#!/usr/bin/env bash
# Prueba del aviso (push) de Firebase en el emulador.
# Ojo: la app necesita la huella SHA-1 de la firma registrada en el proyecto de Firebase
# (calendario-toby, app com.voyagerfiles); sin ella Firebase contesta AUTHENTICATION_FAILED.
# Mide cuanto tarda la app en despertar y hacer la cola cuando el telefono esta cerrado.
# Todo lo que produce va a RUNNER_TEMP/push; el paso que publica copia de ahi.
raiz="${GITHUB_WORKSPACE:-$(pwd)}"
cd "$raiz" || true
dest="${RUNNER_TEMP:-/tmp}/push"
mkdir -p "$dest"
log="$dest/push.txt"
: > "$log"
exec >> "$log" 2>&1
set -ex

COLA="https://archivos-cola2.cesarronier.workers.dev"
CLAVE="${COLA_DEVICE_KEY:?falta COLA_DEVICE_KEY}"

adb kill-server || true
adb start-server || true
timeout 300 adb wait-for-device || { echo "el emulador no respondio"; exit 1; }
timeout 300 bash -c 'until adb shell service check input | grep -q "found"; do sleep 2; done'
adb root || true

apk=$(ls -1 "$raiz"/apk/*.apk 2>/dev/null | grep -v unsigned | head -1)
if [ -z "$apk" ]; then apk=$(find "$raiz" -name '*.apk' ! -name '*unsigned*' 2>/dev/null | head -1); fi
echo "APK encontrado: [$apk]"
# Prueba de si R8 corrio de verdad: con minificado queda mapping.txt y hay menos dex.
if [ -f app/build/outputs/mapping/release/mapping.txt ]; then
  echo "R8: SI (hay mapping.txt, $(wc -l < app/build/outputs/mapping/release/mapping.txt) lineas)"
else
  echo "R8: NO (no hay mapping.txt)"
fi
echo "dex en el APK: $(unzip -l "$apk" 2>/dev/null | grep -c "classes.*[.]dex" || echo "?")"
# Deja el diagnostico en la cola: la rama capturas a veces publica el archivo viejo y desde
# aqui no se puede leer el registro del trabajo.
{
  if [ -f app/build/outputs/mapping/release/mapping.txt ]; then r8="si"; else r8="no"; fi
  dex=$(unzip -l "$apk" 2>/dev/null | grep -c "classes.*[.]dex" || echo "?")
  tam=$(stat -c %s "$apk" 2>/dev/null || echo "?")
  python3 -c '
import json, os, sys
r8, dex, tam = sys.argv[1], sys.argv[2], sys.argv[3]
try:
    lineas = open(sys.argv[4], encoding="utf-8", errors="replace").read().splitlines()
except Exception:
    lineas = []
pistas = [l for l in lineas if ("Installations" in l or "AUTHENTICATION" in l or "PERMISSION_DENIED" in l or "403" in l or "Gestor" in l)]
print(json.dumps({"id": "pushdiag", "estado": "diagnostico", "archivos": 0, "bytes": 0,
                  "detalle": {"r8": r8, "dex": dex, "tam": tam, "pistas": pistas[-25:]}}))
' "$r8" "$dex" "$tam" "$log" > "$dest/diag.json" 2>/dev/null || true
  curl -s -o /dev/null -X POST -H "x-clave: $CLAVE" -H 'content-type: application/json' --data @"$dest/diag.json" "$COLA/recibo" || true
}
if [ -z "$apk" ]; then echo "NO HAY APK PARA INSTALAR"; exit 1; fi
ls -l "$apk"

timeout 300 adb install -r "$apk"
adb shell appops set com.voyagerfiles MANAGE_EXTERNAL_STORAGE allow || true
adb shell pm grant com.voyagerfiles android.permission.POST_NOTIFICATIONS || true
adb logcat -c || true
timeout 120 adb shell am start -n com.voyagerfiles/.app.MainActivity || true

# Primero: el telefono tiene que quedar apuntado en la cola con su identificador de avisos.
listo=no
for i in $(seq 1 80); do
  sleep 3
  if adb logcat -d -s Gestor:I | grep -q "Aviso registrado: enviado=true"; then listo=si; break; fi
done
echo "== registro del telefono en la cola"
adb logcat -d -s Gestor:I | tail -25 || true
echo "== pistas de Firebase en el registro"
# Pistas del registro: lo que dice Firebase Installations cuando rechaza el aparato.
adb logcat -d | grep -i -E "firebase|fcm|installations|FIS|google play services|GCM|GmsCore|403|PERMISSION_DENIED|AUTHENTICATION" | tail -60 || true
if [ "$listo" != "si" ]; then echo "PUSH: el telefono no se registro en la cola"; exit 1; fi

# Se cierra la app del todo: sin aviso no deberia hacer nada hasta la revision de 15 minutos.
adb shell am force-stop com.voyagerfiles
adb logcat -c || true
sleep 3

t0=$(date +%s)
resp=$(curl -s -X POST -H "x-clave: $CLAVE" -H "x-dispositivo: emulador" "$COLA/autoprueba")
echo "autoprueba: $resp"
id=$(printf '%s' "$resp" | python3 -c 'import json,sys; print(json.load(sys.stdin)["orden"]["id"])')
aviso=$(printf '%s' "$resp" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("aviso",""))')
echo "aviso que mando la cola: $aviso"

encontrado=no
for i in $(seq 1 40); do
  sleep 3
  if curl -s -H "x-clave: $CLAVE" "$COLA/recibo?id=$id" | grep -q '"ok":true'; then encontrado=si; break; fi
done
t1=$(date +%s)
echo "== registro de la app durante la prueba"
adb logcat -d -s Gestor:I | tail -30 || true
if [ "$encontrado" = "si" ]; then
  echo "PUSH: despertó y respondio en $((t1-t0)) segundos con la app cerrada"
else
  echo "PUSH: NO respondio en $((t1-t0)) segundos con la app cerrada"
  exit 1
fi
