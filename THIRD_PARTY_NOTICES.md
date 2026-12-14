# Third-Party Notices, Licenses & Trademark Disclaimer

CForge IDE is licensed under the **Apache License 2.0** (see `LICENSE`). All original CForge IDE Kotlin/C++ source code, JNI PTY bridge, pure-Kotlin APT client (`TermuxAptClient.kt`), and desktop compatibility shims (`conio.h`, `windows.h`, `ncurses.h`, `SDL2/SDL.h`) are original works.

## Trademark Disclaimer
- **CForge IDE** is an independent open-source project and is **not affiliated with, endorsed by, or sponsored by JetBrains s.r.o.** (makers of CLion / IntelliJ) or **Termux**.
- All JetBrains assets used in this project are exclusively from JetBrains' official open-source repositories under Apache-2.0 and SIL OFL-1.1.

## On-Demand User Downloads (`pkg install`)
- Third-party C/C++ header libraries and ARM64 packages downloaded on-demand by the user via `pkg install` (from GitHub or public Termux APT mirrors) are **not bundled** inside the CForge IDE APK and remain subject to their respective upstream open-source licenses.

---

## 1. UI Icons & Typography
- **JetBrains IntelliJ Platform ExpUI Icons** (`app/src/main/res/drawable/ic_expui_*.xml`)
  - Source: https://github.com/JetBrains/intellij-community/tree/master/platform/icons/src/expui
  - License: **Apache License 2.0**
- **JetBrains Mono Font** (`app/src/main/res/font/jetbrains_mono_*.ttf`)
  - Source: https://github.com/JetBrains/JetBrainsMono
  - License: **SIL Open Font License 1.1 (OFL-1.1)**

## 2. Compiler, Linker, Build Systems, LSP, Debugger & Git
- **LLVM / Clang / LLD / clangd / LLDB / libc++ / compiler-rt / libunwind (LLVM 21)**: **Apache License 2.0 with LLVM Exception** (`libLLVM.so`, `libclang-cpp.so`, `libclang_bin.so`, `libclangd_bin.so`, `liblld_bin.so`, `liblldb.so`, `liblldb_bin.so`, `liblldb_server.so`, `libc++_shared.so`) — https://github.com/llvm/llvm-project
- **CMake 4.5** (`libcmake_bin.so`, `assets/cmake_share.zip`): **BSD 3-Clause License** — https://cmake.org
- **Ninja 1.13** (`libninja_bin.so`): **Apache License 2.0** — https://ninja-build.org
- **Android NDK r27 Sysroot Headers & Runtime Libraries** (`assets/sysroot.zip`): **Apache License 2.0 / BSD / MIT** (Bionic / NDK)

## 3. Runtime Shared Libraries (`app/src/main/jniLibs/arm64-v8a/` — 37 `.so` total, 0 GPL)
- **OpenSSL 4** (`libssl4.so`, `libcrypto4.so`): **Apache License 2.0**
- **libcurl** (`libcurl.so`): **curl / MIT License**
- **libarchive** (`libarchive.so`): **BSD 2-Clause License**
- **libuv** (`libuv.so`), **libexpat** (`libexpat1.so`), **jsoncpp** (`libjsoncpp.so`), **libnghttp2** (`libnghttp2.so`), **libnghttp3** (`libnghttp3.so`), **libngtcp2** (`libngtcp2.so`, `libngtcp2_crypto_ossl.so`): **MIT License**
- **libssh2** (`libssh2.so`), **libedit** (`libedit.so`), **zstd** (`libzstd1.so`): **BSD 3-Clause License**
- **librhash** (`librhash1.so`), **liblzma** (`liblzma5.so`): **0BSD / Public Domain**
- **libbz2** (`libbz210.so`): **bzip2 BSD-style License**
- **Python** (`libpython3.14.so`): **Python Software Foundation License v2 (PSF-2.0)**
- **libxml2** (`libxml2_.so`), **ncurses** (`libncurs6.so`, `libpanelw6.so`), **libffi** (`libffi.so`): **MIT License**
- **zlib** (`libz1.so`): **zlib License**
- **libandroid-spawn** (`libandroid-spawn.so`), **libandroid-support** (`libandroid-support.so`): **MIT / BSD / Apache 2.0**
- **GNU libiconv** (`libiconv.so`): **GNU Lesser General Public License (LGPL-2.1-or-later)**, dynamically linked as a separate shared library (`libiconv.so`) in compliance with LGPL-2.1 Section 6. Upstream source: https://www.gnu.org/software/libiconv/

## 4. Android, Kotlin & JVM Dependencies (`app/build.gradle.kts`)
- **AndroidX Core, Compose UI / Foundation / Material3, Activity Compose, Kotlin Coroutines**: **Apache License 2.0**
- **Eclipse JGit** (`org.eclipse.jgit:org.eclipse.jgit:5.13.3.202401111512-r`): **Eclipse Distribution License 1.0 (BSD 3-Clause)** — https://www.eclipse.org/jgit/
- **SLF4J NOP** (`org.slf4j:slf4j-nop:1.7.36`): **MIT License** — https://www.slf4j.org/
- **XZ for Java** (`org.tukaani:xz:1.10`): **0BSD / Public Domain** — https://tukaani.org/xz/java.html
