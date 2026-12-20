#!/usr/bin/env bash
# Ejercita las tres funciones nuevas dentro del emulador: papelera, comprimir video y
# carpeta con contrasena. Deja capturas en $dest y dice por escrito que paso y que no.
dest="${RUNNER_TEMP:-/tmp}/prueba"
ui() { python3 "$(dirname "$0")/ui.py" "$@"; }

# Vuelve a la pantalla principal de la app antes de cada prueba: si una prueba anterior
# salio de la app, los toques acabarian en el lanzador del telefono.
abrir_app() {
  # Cerrar del todo y volver a abrir: asi cada prueba empieza en la pantalla principal,
  # y ademas sirve para comprobar que la carpeta protegida se vuelve a cerrar al salir.
  adb shell am force-stop com.voyagerfiles >/dev/null 2>&1 || true
  sleep 2
  adb shell am start -n com.voyagerfiles/.app.MainActivity >/dev/null 2>&1 || true
  sleep 7
  # Si el sistema pregunta algo (por ejemplo el permiso de notificaciones), cerrarlo.
  ui tocar "^(ALLOW|DON'T ALLOW|Permitir|No permitir)$" >/dev/null 2>&1 || true
  sleep 1
}

echo "== FUNCION 1: papelera (borrar y restaurar)"
abrir_app
# La carpeta va con nombre que queda arriba en la lista (la raiz esta ordenada por nombre
# y un archivo suelto quedaria abajo, fuera de la pantalla) y el archivo va adentro.
carpeta_f1=AAA
archivo=/storage/emulated/0/$carpeta_f1/borrame.txt
adb shell "mkdir -p '/storage/emulated/0/$carpeta_f1'" || true
adb shell "echo 'archivo de prueba' > '$archivo'" || true
ui tocar "Internal shared storage|Almacenamiento interno"
sleep 4
seleccion=no
for intento in 1 2 3; do
  ui tocar "^($carpeta_f1)$" || true
  sleep 3
  if ui mantener "borrame.txt"; then seleccion=si; break; fi
  sleep 2
  adb shell input keyevent 4 || true
  sleep 2
done
ui captura "$dest/f1-seleccion.png"
borrado=no
if [ "$seleccion" = si ]; then
  if ui tocar "^(Borrar)$"; then
    sleep 2
    ui captura "$dest/f1-dialogo.png"
    if ui tocar "Mover a la papelera"; then
      sleep 4
      # Prueba dura: el archivo tiene que desaparecer del almacenamiento.
      if adb shell "[ ! -f '$archivo' ]"; then borrado=si; fi
    fi
  fi
fi
ui captura "$dest/f1-borrado.png"
# La basura esta en la pantalla de inicio, no dentro de la carpeta.
abrir_app
if ! ui tocar "^(Basura)$"; then
  # Si la tarjeta de la basura quedo abajo, subir la pantalla y volver a buscarla.
  adb shell input swipe 540 1800 540 700 300 || true
  sleep 2
  ui tocar "^(Basura)$" || true
fi
sleep 3
ui captura "$dest/f1-papelera.png"
aparece=no
restaurado=no
if ui existe "borrame.txt"; then
  aparece=si
  if ui mantener "borrame.txt"; then
    sleep 2
    ui tocar "Restaurar" || true
    sleep 4
  fi
  ui captura "$dest/f1-restaurado.png"
  if adb shell "[ -f '$archivo' ]"; then restaurado=si; fi
fi
echo "F1 papelera: seleccion=$seleccion borrado=$borrado aparece_en_papelera=$aparece restaurado=$restaurado"
if [ "$seleccion" = si ] && [ "$borrado" = si ] && [ "$aparece" = si ] && [ "$restaurado" = si ]; then
  echo "F1 papelera: funciona entera"
else
  echo "F1 papelera: NO funciona entera"
fi

echo "== FUNCION 2: comprimir video"
abrir_app
video=/storage/emulated/0/DCIM/prueba-video.mp4
if adb shell "[ -f '$video' ]"; then
  ui tocar "Internal shared storage|Almacenamiento interno"
  sleep 3
  ui tocar "^(Cámara|Camara|DCIM)$"
  sleep 3
  ui captura "$dest/f2-lista.png"
  # abrir el menu de la fila del video
  ui tocar "opciones para prueba-video\\.mp4"
  sleep 3
  ui captura "$dest/f2-menu.png"
  echo "--- textos que se ven en el menu:"
  ui dump | head -25
  if ui tocar "Comprimir video"; then
    sleep 2
    ui captura "$dest/f2-dialogo.png"
    if ui tocar "^(Comprimir)$"; then
      # Esperar a que el dialogo diga que termino (o que fallo), no solo a que exista el archivo.
      for i in $(seq 1 60); do
        sleep 5
        if ui dump | grep -qE "Video comprimido|No se pudo comprimir"; then break; fi
      done
      sleep 2
      ui captura "$dest/f2-hecho.png"
      echo "--- lo que dice el dialogo:"
      ui dump | grep -oE "(Video comprimido|No se pudo comprimir)[^\"]{0,80}" | head -3
      dialogo=no
      if ui dump | grep -q "Video comprimido"; then
        dialogo=si
      fi
      echo "F2 video: el dialogo dice Video comprimido=$dialogo"
      original=$(adb shell "stat -c %s '$video'" | tr -d '\r')
      comprimido=$(adb shell "stat -c %s '/storage/emulated/0/DCIM/prueba-video-comprimido.mp4'" 2>/dev/null | tr -d '\r')
      echo "F2 video: original=$original comprimido=$comprimido"
      peso=no
      if [ -n "$comprimido" ] && [ "$comprimido" -gt 0 ] 2>/dev/null && [ "$comprimido" -lt "$original" ]; then
        peso=si
      fi
      echo "F2 video: bajo el peso=$peso"
      # El archivo tiene que ser un video de verdad y abrirse en el reproductor.
      valido=no
      if adb pull "/storage/emulated/0/DCIM/prueba-video-comprimido.mp4" "$dest/comprimido.mp4" >/dev/null 2>&1; then
        datos_video=$(python3 "$(dirname "$0")/mp4info.py" "$dest/comprimido.mp4")
        echo "F2 video: datos del comprimido=$datos_video"
        if python3 "$(dirname "$0")/mp4info.py" "$dest/comprimido.mp4" >/dev/null 2>&1; then valido=si; fi
        echo "F2 video: el archivo es un video valido=$valido"
      else
        echo "F2 video: no se pudo sacar el comprimido del aparato"
      fi
      adb shell am start -a android.intent.action.VIEW -t video/mp4 \
        -d "file:///storage/emulated/0/DCIM/prueba-video-comprimido.mp4" >/dev/null 2>&1 || true
      sleep 6
      ui captura "$dest/f2-reproduce.png"
      reproductor=si
      if adb logcat -d -t 400 | grep -qE "MediaPlayer.*error|Unable to instantiate|no activity found"; then
        reproductor=no
      fi
      echo "F2 video: se abrio en el reproductor=$reproductor"
      if [ "$dialogo" = si ] && [ "$peso" = si ] && [ "$valido" = si ] && [ "$reproductor" = si ]; then
        echo "F2 video: funciona entera"
      else
        echo "F2 video: NO funciona entera (dialogo=$dialogo peso=$peso valido=$valido reproductor=$reproductor)"
      fi
    fi
  fi
else
  echo "F2 video: no hay video de prueba en el aparato"
fi
adb shell input keyevent 4 || true

echo "== FUNCION 3: carpeta con contrasena"
abrir_app
# Nombre que queda primero en la lista (la raiz esta ordenada por nombre y la carpeta
# se perderia abajo, fuera de la pantalla).
carpeta=AAAProtegida
adb shell "mkdir -p '/storage/emulated/0/$carpeta'" || true
adb shell "echo dentro > '/storage/emulated/0/$carpeta/adentro.txt'" || true
ui tocar "Internal shared storage|Almacenamiento interno"
sleep 3
ui captura "$dest/f3-antes.png"
protegida=no
if ui tocar "opciones para $carpeta"; then
  sleep 2
  if ui tocar "Proteger carpeta"; then
    sleep 2
    adb shell input text "clave123"
    sleep 1
    ui captura "$dest/f3-contrasena.png"
    if ui tocar "^(Guardar|Save)$"; then
      sleep 3
      protegida=si
    fi
  fi
fi
echo "F3 carpeta: se protegio=$protegida"
# cerrar la app del todo y volver a entrar
adb shell am force-stop com.voyagerfiles
sleep 2
adb shell am start -n com.voyagerfiles/.app.MainActivity
sleep 6
ui tocar "Internal shared storage|Almacenamiento interno"
sleep 3
ui tocar "^($carpeta)$"
sleep 3
ui captura "$dest/f3-pide-contrasena.png"
echo "--- lo que se ve al entrar:"
ui dump | head -20
pide=no
ve=no
if ui dump | grep -q "Contrasena" && ui dump | grep -q "Guardar"; then pide=si; fi
if ui dump | grep -q "adentro.txt"; then ve=si; fi
echo "F3 carpeta: se protegio=$protegida pide_contrasena=$pide se_ve_el_contenido=$ve"
if [ "$protegida" = si ] && [ "$pide" = si ] && [ "$ve" = no ]; then
  echo "F3 carpeta: pide la contrasena y no deja ver el contenido"
else
  echo "F3 carpeta: NO queda bien"
fi
