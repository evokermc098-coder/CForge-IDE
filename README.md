# CForge IDE

Standalone, zero-root, zero-Termux native ARM64 C/C++ IDE for Android, designed with official open-source JetBrains Int UI (ExpUI) dark icons (Apache-2.0) and JetBrains Mono (SIL OFL-1.1).

## Features
- **Standalone ARM64 Toolchain**: Bundled Clang 21, LLD 21, `clangd` 21 LSP, LLDB 21 (`lldb` + `lldb-server`), Android NDK r27 (API 29) sysroot with incremental `.o` build caching.
- **Desktop Compatibility Shims**: `<conio.h>`, `<windows.h>`, `<ncurses.h>`, and interactive touch-enabled `<SDL2/SDL.h>` rendered directly in the IDE Display tab.
- **Pro Code Editor**: Syntax highlighting, `clangd` LSP autocomplete & Go to Definition, Breakpoint gutter, simulated right-click Context Menus (Editor, Tabs, Project Tree), Soft-Wrap, Auto-Indent, Undo/Redo, Find & Replace, C/C++ Reformat, Snippets, and Hardware Keyboard Shortcuts.
- **Visual LLDB Debugger**: Breakpoints, Resume/Step Over/Step Into, parsed Variables & clickable Call Stack, Expression Evaluation.
- **CMake & Multi-Project**: `CMakeLists.txt` parser (`file(GLOB)`, `add_library`, `target_link_libraries`), project switcher with C++17 / C17 / SDL2 Touch templates.
- **AI Coding Agent & MCP**: Multi-turn tool-calling agent (Gemini, OpenAI, DeepSeek, Ollama LAN) with visual Diff Apply/Reject, 6 built-in IDE MCP tools, and Remote HTTP/SSE MCP Client.
- **Built-in VCS & Local History**: Branching, Diff, Commit, Log, Rollback, and automatic Local History snapshots.
- **On-Demand C/C++ Package Manager**: Download permissive single-header libraries (`nlohmann/json`, `stb_image`, `doctest`, `picosha2`) directly from upstream GitHub.

## Licenses
See [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
