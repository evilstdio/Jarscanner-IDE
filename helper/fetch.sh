#!/bin/sh
set -e
cd "$(dirname "$0")"
mkdir -p lib
while read -r hash path; do
  file="lib/${path##*/}"
  [ -f "$file" ] || curl -fsSL --retry 3 -o "$file" "https://repo1.maven.org/maven2/$path"
  echo "$hash  $file" | sha256sum -c --quiet -
done < libraries.txt
