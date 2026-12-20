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
}

echo "== FUNCION 1: papelera (borrar y restaurar)"
abrir_app
adb shell "echo 'archivo de prueba' > '/storage/emulated/0/borrame.txt'" || true
ui tocar "Internal shared storage|Almacenamiento interno"
sleep 4
if ui mantener "borrame.txt"; then
  sleep 2
  ui captura "$dest/f1-seleccion.png"
  if ui tocar "^(Borrar|Delete)$"; then
    sleep 2
    ui tocar "^(Borrar|Delete|Mover a la papelera)$"
    sleep 3
  fi
fi
ui captura "$dest/f1-borrado.png"
ui tocar "^(Atras|Back)$" || adb shell input keyevent 4
sleep 2
ui tocar "^(Basura|Trash)$"
sleep 3
ui captura "$dest/f1-papelera.png"
if ui existe "borrame.txt"; then
  echo "F1 papelera: el archivo aparece en la papelera"
  echo "papelera_aparece=si" >> "$GITHUB_STEP_SUMMARY" 2>/dev/null || true
  if ui mantener "borrame.txt"; then
    sleep 2
    ui tocar "^(Restaurar|Restore)$"
    sleep 3
  fi
  ui captura "$dest/f1-restaurado.png"
  if adb shell "[ -f '/storage/emulated/0/borrame.txt' ]"; then
    echo "F1 papelera: restaurado en su sitio"
  else
    echo "F1 papelera: NO se restauro en su sitio"
  fi
else
  echo "F1 papelera: no se pudo comprobar (no aparece en la papelera)"
fi
adb shell input keyevent 4 || true

echo "== FUNCION 2: comprimir video"
abrir_app
video=/storage/emulated/0/DCIM/prueba-video.mp4
if adb shell "[ -f '$video' ]"; then
  ui tocar "Internal shared storage|Almacenamiento interno"
  sleep 3
  ui tocar "^(DCIM)$"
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
      if ui dump | grep -q "Video comprimido"; then
        echo "F2 video: el dialogo dice Video comprimido=si"
      else
        echo "F2 video: el dialogo dice Video comprimido=no (se quedo a medias o fallo)"
      fi
      original=$(adb shell "stat -c %s '$video'" | tr -d '\r')
      comprimido=$(adb shell "stat -c %s '/storage/emulated/0/DCIM/prueba-video-comprimido.mp4'" 2>/dev/null | tr -d '\r')
      echo "F2 video: original=$original comprimido=$comprimido"
      if [ -n "$comprimido" ] && [ "$comprimido" -gt 0 ] 2>/dev/null && [ "$comprimido" -lt "$original" ]; then
        echo "F2 video: bajo el peso"
      else
        echo "F2 video: NO se pudo comprobar que baje el peso"
      fi
      # El archivo tiene que ser un video de verdad y abrirse en el reproductor.
      if adb pull "/storage/emulated/0/DCIM/prueba-video-comprimido.mp4" "$dest/comprimido.mp4" >/dev/null 2>&1; then
        if command -v ffprobe >/dev/null 2>&1; then
          duracion=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$dest/comprimido.mp4" 2>/dev/null | tr -d '\r')
          echo "F2 video: duracion del comprimido=$duracion"
          if [ -n "$duracion" ]; then
            echo "F2 video: el archivo es un video valido=si"
          else
            echo "F2 video: el archivo es un video valido=no"
          fi
        else
          echo "F2 video: no hay ffprobe en el corredor"
        fi
      else
        echo "F2 video: no se pudo sacar el comprimido del aparato"
      fi
      adb shell am start -a android.intent.action.VIEW -t video/mp4 \
        -d "file:///storage/emulated/0/DCIM/prueba-video-comprimido.mp4" >/dev/null 2>&1 || true
      sleep 6
      ui captura "$dest/f2-reproduce.png"
      if adb logcat -d -t 400 | grep -qE "MediaPlayer.*error|Unable to instantiate|no activity found"; then
        echo "F2 video: se abrio en el reproductor=no"
      else
        echo "F2 video: se abrio en el reproductor=si"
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
