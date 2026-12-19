#!/bin/sh
                                                                       
                                                                                                                   
set -e
: "${JDK:=$(ls -d "$HOME"/.cache/jarscanner-ide/jdk-25* | head -1)}"
OUT=$1
W=$(mktemp -d)
mkdir -p "$W/src/com/example/sample/util" "$W/lib/net/fabricmc/api" "$W/jar/META-INF/services" "$W/jar/META-INF/jars" "$W/jar/assets/sample/lang" "$W/inner/org/inner"
cat > "$W/lib/net/fabricmc/api/ModInitializer.java" <<'E'
package net.fabricmc.api;
public interface ModInitializer { void onInitialize(); }
E
cat > "$W/src/com/example/sample/SampleMod.java" <<'E'
package com.example.sample;

import com.example.sample.util.Greeter;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.api.ModInitializer;

public class SampleMod implements ModInitializer {
    public static final String MOD_ID = "sample";
    private final List<String> names = new ArrayList<>();
    private int count = 3;

    @Override
    public void onInitialize() {
        Greeter greeter = new Greeter("Hello");
        this.names.add("Ada");
        this.names.add("Linus");
        this.names.forEach(name -> System.out.println(greeter.greet(name)));
        for (int i = 0; i < this.count; i++) {
            if (i % 2 == 0) {
                System.out.println("Even number: " + i);
            }
        }
    }

    public static class Settings {
        public String server = "https://example.com/api";
        public boolean enabled = true;
    }
}
E
cat > "$W/src/com/example/sample/util/Greeter.java" <<'E'
package com.example.sample.util;

public class Greeter {
    private final String word;

    public Greeter(String word) {
        this.word = word;
    }

    public String greet(String name) {
        return this.word + ", " + name + "!";
    }
}
E
cat > "$W/src/com/example/sample/util/Level.java" <<'E'
package com.example.sample.util;

public enum Level {
    LOW, MEDIUM, HIGH;

    public static String describe(Level level) {
        switch (level) {
            case LOW: return "fine";
            case MEDIUM: return "careful";
            default: return "stop";
        }
    }
}
E
echo 'package org.inner; public class Inside { public static int twice(int x) { return x * 2; } }' > "$W/inner/org/inner/Inside.java"
echo '{
  "schemaVersion": 1,
  "id": "sample",
  "version": "1.4.0",
  "entrypoints": { "main": ["com.example.sample.SampleMod"] }
}' > "$W/jar/fabric.mod.json"
echo '{ "sample.hello": "Hello" }' > "$W/jar/assets/sample/lang/en_us.json"
python -c "
import struct,zlib,sys
n=16;raw=b''.join(b'\0'+b''.join(bytes((60+x*10,120,255-y*8,255)) for x in range(n)) for y in range(n))
c=lambda t,d:struct.pack('>I',len(d))+t+d+struct.pack('>I',zlib.crc32(t+d))
open(sys.argv[1],'wb').write(b'\x89PNG\r\n\x1a\n'+c(b'IHDR',struct.pack('>IIBBBBB',n,n,8,6,0,0,0))+c(b'IDAT',zlib.compress(raw))+c(b'IEND',b''))" "$W/jar/assets/sample/icon.png"
"$JDK/bin/javac" --release 17 -d "$W/libout" "$W/lib/net/fabricmc/api/ModInitializer.java"
"$JDK/bin/javac" --release 17 -d "$W/jar" -cp "$W/libout" $(find "$W/src" -name '*.java')
"$JDK/bin/javac" --release 17 -d "$W/innerout" "$W/inner/org/inner/Inside.java"
"$JDK/bin/jar" --create --file "$W/jar/META-INF/jars/inner-1.0.jar" -C "$W/innerout" .
"$JDK/bin/jar" --create --file "$OUT" -C "$W/jar" .
rm -rf "$W"
