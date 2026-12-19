# Building Jarscanner IDE

These instructions describe the **Windows x64** build. For Linux, see [below](#linux). Run commands from the repository root unless stated otherwise. A fresh checkout needs Java helper dependencies and a Java runtime in addition to npm and Cargo dependencies; they are not downloaded by `npm ci`.

## Prerequisites

- Node.js and npm compatible with the project's Vite version. The local checks were run with Node.js 24.
- Rust with the Windows MSVC toolchain, Cargo, and the Windows build dependencies described in [Tauri's prerequisites](https://v2.tauri.app/start/prerequisites/#windows), including the C++ build tools and WebView2.
- A full **JDK 25** for compiling the Java helper and creating the runtime. The current packaged runtime is based on Eclipse Temurin 25.
- Git for Windows with `sh` available, for `helper/build.sh`.
- Python 3 for helper tests and third-party-notice generation.

Build output goes to `src-tauri/target` by default. To put it somewhere else, set `CARGO_TARGET_DIR`, or set `target-dir` in `src-tauri/.cargo/config.toml`. Git ignores that file because the path only fits one machine.

## 1. Clone and install frontend dependencies

```powershell
git clone https://github.com/evilstdio/Jarscanner-IDE.git
cd Jarscanner-IDE
npm ci
```

## 2. Provision the Java helper libraries

Create `helper/lib/` and place these upstream JARs in it. The filenames below are the dependency inventory used by the current tested build. `sh helper/fetch.sh` downloads them from Maven Central and checks each one against `helper/libraries.txt`.

| Component | Required files in `helper/lib/` |
| --- | --- |
| ASM 9.11.1 | `asm-9.11.1.jar`, `asm-analysis-9.11.1.jar`, `asm-commons-9.11.1.jar`, `asm-tree-9.11.1.jar`, `asm-util-9.11.1.jar` |
| CafeDude 2.6.7 | `cafedude-core-2.6.7.jar` |
| CFR 0.152 | `cfr-0.152.jar` |
| dex2jar 2.4.39 | `d2j-external-2.4.39.jar`, `dex-ir-2.4.39.jar`, `dex-reader-2.4.39.jar`, `dex-reader-api-2.4.39.jar`, `dex-translator-2.4.39.jar`, `dex-writer-2.4.39.jar` |
| Eclipse JDT compiler 3.46.0 | `ecj-3.46.0.jar` |
| Procyon 0.6.0 | `procyon-compilertools-0.6.0.jar`, `procyon-core-0.6.0.jar`, `procyon-expressions-0.6.0.jar`, `procyon-reflection-0.6.0.jar` |
| SLF4J 2.0.17 | `slf4j-api-2.0.17.jar` |
| Vineflower 1.12.0 | `vineflower-1.12.0.jar` |

Keep the corresponding upstream license notices. See [`helper/licenses/`](../helper/licenses/) and the inventory in [`helper/licenses.py`](../helper/licenses.py).

## 3. Build the helper

Set `JDK` to the actual root of your full JDK 25 installation. Forward slashes work with the Git for Windows shell; replace this example path with your own.

```powershell
$env:JDK = 'C:/Program Files/Eclipse Adoptium/jdk-25'
sh helper/build.sh
```

If `sh` is not on PATH, invoke Git for Windows' `bin/sh.exe` explicitly.

The script builds `helper.jar` and `agent.jar`, then copies the library JARs and CLI wrapper into `src-tauri/resources/helper/`. It removes its temporary `helper/out/` and `helper/out-agent/` directories. Do not keep personal files in those build-output directories.

## 4. Prepare the packaged runtime

The desktop application and CLI look for `src-tauri/runtime/bin/java.exe`; setting `JAVA_HOME` alone does not replace this resource.

For a fresh checkout, create a runtime from the same JDK:

```powershell
& "$env:JDK/bin/jlink.exe" --add-modules java.se,jdk.attach,jdk.unsupported,jdk.zipfs --strip-debug --no-header-files --no-man-pages --output src-tauri/runtime
```

`jlink` requires its output directory not to exist. Reuse an already prepared runtime if appropriate; do not delete an existing directory without checking its contents. Keep the generated runtime's legal notices intact.

## 5. Run or package the application

Development desktop application:

```powershell
npm run tauri -- dev
```

This starts the Tauri desktop shell with the Vite frontend. `npm run dev` alone starts the frontend server, but archive operations require the desktop backend.

Before packaging a distribution, generate the dependency notices:

```powershell
python helper/licenses.py
npm run tauri -- build
```

The Tauri build is configured to produce an NSIS installer. Its output is under the selected Cargo target directory's release bundle output; a custom `CARGO_TARGET_DIR` or a local Cargo configuration changes that location.

The package includes `runtime/`, `resources/helper/`, and `resources/LICENSES.txt` according to `src-tauri/tauri.conf.json`. These generated resources, npm dependencies and build outputs are ignored by Git. Do not commit them just to make a local build work.

## Linux

The [Linux workflow](../.github/workflows/linux.yml) builds an AppImage and a `.deb` on Ubuntu 22.04 and lists every package and step it needs. Run it from the Actions tab, or follow the same steps on a Linux computer.

## Checks

After building the helper and preparing the runtime:

```powershell
npx tsc --noEmit
Push-Location src-tauri
cargo test
Pop-Location
sh helper/build.sh
python helper/test/check.py
python helper/test/tools.py
python helper/test/cli.py
```

Keep `JDK` set to the full JDK 25 installation for `helper/build.sh`. Some Python regression helpers currently locate their test JDK under `%USERPROFILE%/.cache/jarscanner-ide/jdk-25.0.5.1+2/bin`; inspect the test helpers if that directory does not match your setup. The application runtime and this full test JDK serve different purposes.

The Python checks use harmless library JARs and generated fixtures. `tools.py` currently exits successfully while reporting one JVM verifier rejection for its forced rewrite of a class in `dex-translator-2.4.39.jar`; that diagnostic also occurs with the original, pre-comment-cleanup Java sources. Do not interpret a zero exit status as proof that every transformation preserved valid bytecode.

## Development CLI

The packaged `.cmd` wrapper expects `helper/` and `runtime/` to be siblings. The source checkout keeps helper output under `resources/helper/` instead, so invoke the CLI directly from the repository root:

```powershell
.\src-tauri\runtime\bin\java.exe -cp 'src-tauri/resources/helper/*' org.jarscanner.ide.Cli help
```

Replace `help` with the desired command and arguments. For a development MCP client, use the same executable and classpath, with `mcp` as the final argument and the repository root as the working directory.

## Repository layout

```text
src/                React interface, editor state and commands
src-tauri/src/      Rust desktop backend and archive handling
helper/src/         Java helper, decompilers and editing tools
helper/agent/       Java instrumentation agent
helper/test/        Java-helper regression checks
helper/licenses/    Third-party license texts
test/               Desktop/frontend test utilities
public/             Static application assets
```
