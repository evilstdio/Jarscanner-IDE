<p align="center">
  <img src="public/mascot.png" width="112" alt="Jarscanner mascot">
</p>

<h1 align="center">Jarscanner IDE</h1>

<p align="center">
  A desktop workspace for understanding and editing Java archives.
</p>

<p align="center">
  <a href="#features">Features</a> ·
  <a href="#getting-started">Getting started</a> ·
  <a href="docs/BUILDING.md">Build from source</a> ·
  <a href="#command-line--mcp">CLI &amp; MCP</a> ·
  <a href="https://github.com/evilstdio/Jarscanner-IDE/issues">Issues</a>
</p>

Open a JAR, follow a call, compare what three decompilers produce, and move between Java and bytecode without leaving the editor. Make a change, build it, and save a patched copy. Jarscanner IDE brings archive exploration, editing tools and optional malware scanning into one Windows and Linux desktop application.

The interface uses React and Monaco, the desktop backend uses Rust and Tauri, and a Java helper handles decompilation and bytecode transformations.

## Features

### Explore from either side

- Switch between **Vineflower, CFR and Procyon**, with configurable decompiler options and fallback.
- Read Java and bytecode side by side, with instruction-to-source navigation where the decompiler provides line information.
- Jump to definitions, find usages, inspect class outlines, and navigate back and forward.
- Search archive contents, string and numeric constants, member references, and instruction sequences.
- Browse nested archives and resources, including supported APK/DEX content.

### Edit and rebuild

- Edit decompiled Java and compile changes back into the archive. Additional library JARs can help resolve missing dependencies.
- Edit assembled bytecode with diagnostics, or turn a Java snippet into instructions.
- Rename classes, methods and fields together with their references.
- Import and export **Tiny v1/v2, SRG, TSRG, ProGuard and Enigma** mappings.
- Apply code-cleanup passes, repair supported malformed classes, and compare similar classes across archives.
- Undo file changes and save a patched copy rather than editing the original archive in place.

### Extend the workspace

- Run your own Java workspace scripts and plugins.
- Use the helper's command-line interface for repeatable inspection and editing tasks.
- Connect an MCP client to the local command-line tools over stdio.
- Inspect a trusted running Java program and send supported method changes back through instrumentation.

### Scan when you choose

Send the original archive to [Jarscanner](https://jarscanner.org) and inspect the returned findings alongside the code. Scanning requires a Jarscanner API key; local archive inspection and editing do not.

**Scanning is a server upload, not an offline scan.** Submitted files may be shared for security research. Do not submit confidential material. See [safety and privacy](#safety-and-privacy) before analyzing untrusted files.

## Getting started

The application runs on **Windows x64** and **Linux x64**. Download it from [Releases](https://github.com/evilstdio/Jarscanner-IDE/releases):

- **Windows:** the `.exe` setup. It is not signed yet, so Windows may warn about an unknown publisher.
- **Ubuntu, Debian and Mint:** the `.deb` package.
- **Other Linux distributions:** the `.AppImage`. Allow it to run as a program first, for example with `chmod +x`.

The Linux version is new and has only been tested on Ubuntu 22.04. To build the application yourself, follow the [source-build guide](docs/BUILDING.md).

Packaged builds include the Java runtime and helper libraries; a separate Java installation is not needed to use a complete packaged build. A source checkout alone does **not** include those generated resources.

1. Open an archive with **Ctrl+O**.
2. Choose a class in the file tree and select a decompiler.
3. Use **F12** to follow a definition or **Shift+F12** to find references.
4. Edit Java or use **Ctrl+E** for bytecode. Build with **Ctrl+B**.
5. Save a patched copy with **Ctrl+S** and test it in the appropriate environment.

To use scanning, add your API key under **Settings → Scanning**, then choose **Scan this JAR**. Scanning uses the original file, not an unsaved editor draft.

### A few useful shortcuts

| Action | Default shortcut |
| --- | --- |
| Open archive | Ctrl+O |
| Go to class, file or string | Ctrl+P |
| Command palette | Ctrl+Shift+P |
| Search all files | Ctrl+Shift+F |
| Go to definition / find usages | F12 / Shift+F12 |
| Rename | F2 |
| Edit bytecode | Ctrl+E |
| Build / save patched copy | Ctrl+B / Ctrl+S |
| Back / forward | Alt+Left / Alt+Right |

Shortcuts can be changed in Settings.

## Command line & MCP

The packaged helper directory contains `jarscanner-cli.cmd` on Windows and `jarscanner-cli` in the Linux `.deb`. Run it without arguments for the complete command list. From the installed application's directory:

```powershell
.\helper\jarscanner-cli.cmd summary .\example.jar
.\helper\jarscanner-cli.cmd decompile .\example.jar com.example.Main --engine CFR
.\helper\jarscanner-cli.cmd bytecode .\example.jar com.example.Main
.\helper\jarscanner-cli.cmd usages .\example.jar Main
```

Other commands cover constants, instruction searches, assembly, renaming, mappings, cleanup, comparison and scripts. Commands that write archives require an output path; replacing an existing output requires `--overwrite`.

For the different source-checkout layout, use the [development CLI command](docs/BUILDING.md#development-cli).

For an MCP-capable client, launch that same wrapper with the argument `mcp` using the client's **stdio** server configuration. Use an absolute path to the wrapper; this is not a remote HTTP endpoint. The client must open an archive before using tools that operate on its contents. Review which tools the client is allowed to invoke, especially editing and scripting tools.

## Safety and privacy

- **Archive inspection is not application launch.** Opening, browsing and decompiling an archive do not launch its application entry point. Keep suspicious files out of normal application launch workflows.
- **This is not a malware sandbox.** A desktop process boundary is not an isolation guarantee. Use a disposable, isolated environment for hostile inputs.
- **Scripts and plugins execute code.** They have the permissions of the helper process. Run only scripts and plugin JARs you trust.
- **Live inspection modifies a running process.** Attaching loads an instrumentation agent into the selected program. Use it only on trusted programs you own or are authorized to inspect.
- **Scanning is optional and remote.** It uploads the original archive to the Jarscanner API and consumes your plan's quota. API keys are stored through Windows Credential Manager, or through the desktop's password store on Linux. Treat returned findings and potentially sensitive evidence accordingly.
- **A clean result is not a guarantee.** Decompilation, analysis and detection all have limitations.

## Limitations

Decompiled source is a reconstruction, not the original source code. Missing libraries, obfuscation and unsupported bytecode can prevent correct decompilation or recompilation; switching decompilers may help, but cannot guarantee recovery.

Some transformations can produce output the JVM or target application rejects. In particular, the current library regression tests report a verifier rejection for a forced bytecode rewrite in `dex-translator-2.4.39.jar`. Validate patched files before relying on them. Android conversion and editing are not a replacement for a complete Android build toolchain, and modifying signed archives can invalidate their signatures.

There is no macOS version. Feature parity with other reverse-engineering tools is not claimed.

## Developing

See [Building Jarscanner IDE](docs/BUILDING.md) for prerequisites, the exact helper-library inventory, Java runtime preparation, development commands and tests. Binary dependencies and generated resources are intentionally excluded from Git.

## Feedback and contributions

[Report a bug or propose an improvement](https://github.com/evilstdio/Jarscanner-IDE/issues). Include the application version, the action that failed, the selected decompiler, and a minimal benign reproduction when possible.

Do not post credentials, confidential archives or live malware in public issues. Keep pull requests focused, and run the relevant checks in the build guide.

## Licensing and acknowledgements

A project-wide source license has not yet been specified in this repository.

Third-party components retain their respective licenses. License texts are kept in [`helper/licenses/`](helper/licenses/), and [`helper/licenses.py`](helper/licenses.py) collects distribution notices into `src-tauri/resources/LICENSES.txt`. The packaged Java runtime also includes its own legal notices. These notices must accompany redistributed components.

Jarscanner IDE builds on Tauri, React, Monaco, ASM, Vineflower, CFR, Procyon, Eclipse JDT, dex2jar, CafeDude and the other dependencies listed in the package manifests and distribution notices.
