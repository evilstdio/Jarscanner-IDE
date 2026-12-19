#!/bin/sh
set -e
out=$(cd "$1" && pwd)
jar=$(pwd)/helper/lib/slf4j-api-2.0.17.jar
sudo apt-get install -qy "$out"/*.deb
cli=$(dpkg -L "$(dpkg-deb -f "$out"/*.deb Package)" | grep '/jarscanner-cli$')
"$cli" decompile "$jar" org.slf4j.LoggerFactory | grep -q 'class LoggerFactory'
echo "command line: ok"

export DISPLAY=:77 APPIMAGE_EXTRACT_AND_RUN=1
Xvfb :77 -screen 0 1440x900x24 & 
sleep 2
openbox &
sees() {
  for i in 1 2 3 4 5 6 7 8; do
    sleep 2
    import -window root "$out/$name-$1.png"
    convert "$out/$name-$1.png" -crop 1130x780+309+40 +repage -colorspace Gray -negate -resize 300% "$out/read.png"
    tesseract "$out/read.png" stdout --psm 6 2> /dev/null > "$out/read.txt" || true
    if grep -qE "$2" "$out/read.txt"; then rm "$out/read.png" "$out/read.txt"; echo "$name $1: ok"; return; fi
  done
  echo "::error::$name: no $1 in the editor. Read: $(head -c 1500 "$out/read.txt" | tr '\n' '|')"
  exit 1
}
try() {
  name=$1; shift
  dbus-run-session -- "$@" "$jar" > "$out/$name.log" 2>&1 &
  for i in $(seq 40); do xdotool search --name 'Jarscanner IDE' > /dev/null 2>&1 && pgrep -f org.jarscanner.ide.Main > /dev/null && break; sleep 1; done
  sleep 6
  import -window root "$out/$name.png"
  if ! pgrep -f org.jarscanner.ide.Main > /dev/null; then echo "::error::$name: the Java helper is not running. $(tail -c 800 "$out/$name.log" | tr '\n' ' ')"; exit 1; fi
  colours=$(identify -format %k "$out/$name.png")
  [ "$colours" -gt 100 ] || { echo "::error::$name: the window looks empty ($colours colours)"; exit 1; }
  xdotool mousemove 157 297 click --repeat 2 --delay 80 1
  sees code 'LoggerFactory *[{]'
  xdotool mousemove 900 400 click 1 key ctrl+Home type --delay 30 'MARKER '
  sees typing 'MARKER'
  echo "$name: ok, $colours colours"
  pkill -x jarscanner-ide || true
  sleep 3
  if pgrep -f org.jarscanner.ide.Main > /dev/null; then echo "::error::$name: Java kept running after the app closed"; exit 1; fi
}
chmod +x "$out"/*.AppImage
try deb jarscanner-ide
try appimage "$out"/*.AppImage
