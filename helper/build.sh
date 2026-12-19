#!/bin/sh
                                                                                         
set -e
cd "$(dirname "$0")"
: "${JDK:=$(ls -d "$HOME"/.cache/jarscanner-ide/jdk-25* | head -1)}"
case "$(uname)" in Linux) separator=:; cli=jarscanner-cli ;; *) separator=';'; cli=jarscanner-cli.cmd ;; esac
rm -rf out && mkdir -p out ../src-tauri/resources/helper
"$JDK/bin/javac" -nowarn -d out -cp "$(ls lib/*.jar | tr '\n' "$separator")" $(find src -name '*.java')
"$JDK/bin/jar" --create --file ../src-tauri/resources/helper/helper.jar -C out .
mkdir -p out-agent && printf 'Agent-Class: org.jarscanner.agent.Agent\nCan-Redefine-Classes: true\nCan-Retransform-Classes: true\n' > out-agent/manifest
"$JDK/bin/javac" -nowarn -Xlint:-options --release 8 -d out-agent/classes $(find agent -name '*.java')
"$JDK/bin/jar" --create --file ../src-tauri/resources/helper/agent.jar --manifest out-agent/manifest -C out-agent/classes .
cp lib/*.jar "$cli" ../src-tauri/resources/helper/
rm -rf out out-agent
