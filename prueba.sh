P=app.diapason.musica; A=$P/com.hiresia.audioplayer.ui
curl -sL -o d.apk https://github.com/NeroRhoads/diapason/releases/download/apk-ultima/Diapason.apk
i=1; for t in "Prueba uno|Linkin Park|Disco A" "Prueba dos|Daft Punk|Disco B" "Prueba tres|Olivia Rodrigo|Disco C"; do IFS='|' read a b c <<<"$t"
ffmpeg -loglevel error -y -f lavfi -i "sine=frequency=$((i*200)):duration=70" -metadata title="$a" -metadata artist="$b" -metadata album="$c" -metadata track=$i p$i.mp3; i=$((i+1)); done
adb root; sleep 3; adb wait-for-device
adb install -g d.apk
for i in 1 2 3; do adb push p$i.mp3 /sdcard/Music/ >/dev/null; done
adb logcat -c || true
shot(){ adb exec-out screencap -p > s.png; convert s.png -resize 360x s.jpg; echo "IMG $1 $(base64 -w0 s.jpg)"; }
for i in 1 2 3; do adb shell am start -a android.intent.action.VIEW -d file:///sdcard/Music/p$i.mp3 -t audio/mpeg -n $A.MainActivity >/dev/null; sleep 38; [ $i = 1 ] && shot tocando; done
adb shell dumpsys package $P | grep versionName
echo "== abrir Tu musica y salir rapido"
for n in 1 2 3 4 5; do adb shell am start -n $A.ListeningActivity; sleep 2.5; [ $n = 1 ] && shot tumusica; adb shell input keyevent BACK; sleep 25; done
shot despues
echo "== registro de errores"
adb shell am force-stop $P
adb shell "echo 'Diapason prueba de registro' > /data/data/$P/files/ultimo_error.txt; chmod 666 /data/data/$P/files/ultimo_error.txt"
adb shell am start -n $A.MainActivity; sleep 6; shot registro
adb shell ls /data/data/$P/files | grep ultimo || echo "aviso mostrado y archivo borrado"
echo "== CRASH"; adb logcat -d -b crash | head -60
adb logcat -d | grep -E 'PlayHistory|TrackCover|MusicBrainz' | tail -20
echo "== FIN"
