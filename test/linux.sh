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
try() {
  name=$1; shift
  dbus-run-session -- "$@" "$jar" > "$out/$name.log" 2>&1 &
  for i in $(seq 40); do xdotool search --name 'Jarscanner IDE' > /dev/null 2>&1 && pgrep -f org.jarscanner.ide.Main > /dev/null && break; sleep 1; done
  sleep 6
  import -window root "$out/$name.png"
  if ! pgrep -f org.jarscanner.ide.Main > /dev/null; then echo "::error::$name: the Java helper is not running. $(tail -c 800 "$out/$name.log" | tr '\n' ' ')"; exit 1; fi
  colours=$(identify -format %k "$out/$name.png")
  [ "$colours" -gt 100 ] || { echo "::error::$name: the window looks empty ($colours colours)"; exit 1; }
  echo "$name: ok, $colours colours"
  pkill -x jarscanner-ide || true
  sleep 3
  if pgrep -f org.jarscanner.ide.Main > /dev/null; then echo "::error::$name: Java kept running after the app closed"; exit 1; fi
}
chmod +x "$out"/*.AppImage
try deb jarscanner-ide
try appimage "$out"/*.AppImage
