package com.cforge.ide.core

import android.content.Context
import java.io.File

class ProjectManager(context: Context) {
    val projectsRoot = File(context.filesDir, "projects")

    fun ensureDefaultProject(): File {
        projectsRoot.mkdirs()
        val demo = File(projectsRoot, "HelloCForge")
        if (!demo.exists()) demo.mkdirs()

        val mainCpp = File(demo, "main.cpp")
        if (!mainCpp.exists()) {
            mainCpp.writeText(
                """#include <iostream>
#include <vector>
#include <string>
#include <conio.h>
#include <windows.h>

int main() {
    SetConsoleOutputCP(CP_UTF8);
    std::cout << "\033[1;32m=== CForge IDE (Standalone Clang 21 ARM64) ===\033[0m\n";
    std::cout << "Desktop <conio.h> & <windows.h> shims active!\n\n";

    std::vector<std::string> features = {
        "Int UI Dark Theme + JetBrains Mono",
        "Zero Termux / Zero Root Standalone Compiler",
        "Clangd LSP Autocomplete & Live Diagnostics"
    };
    for (size_t i = 0; i < features.size(); ++i) {
        std::cout << "  [" << (i + 1) << "] " << features[i] << "\n";
        Sleep(100);
    }

    std::cout << "\nEnter your name: " << std::flush;
    std::string name;
    if (std::getline(std::cin, name) && !name.empty()) {
        std::cout << "\033[1;36mHello, " << name << "! Ready to code C++ on mobile.\033[0m\n";
    }
    return 0;
}
"""
            )
        }

        val sdlDemo = File(demo, "sdl_demo.cpp")
        if (!sdlDemo.exists()) {
            sdlDemo.writeText(
                """#include <SDL2/SDL.h>
#include <iostream>

int main() {
    SDL_Init(SDL_INIT_VIDEO);
    const int W = 360, H = 200;
    SDL_Window* win = SDL_CreateWindow("CForge SDL2 Demo", 0, 0, W, H, SDL_WINDOW_SHOWN);
    SDL_Renderer* ren = SDL_CreateRenderer(win, -1, SDL_RENDERER_ACCELERATED);

    int x = 30, y = 40, vx = 4, vy = 3;
    std::cout << "Rendering 180 frames of desktop SDL2 graphics...\n" << std::flush;

    for (int frame = 0; frame < 180; ++frame) {
        SDL_SetRenderDrawColor(ren, 30, 31, 34, 255);
        SDL_RenderClear(ren);

        // Grid lines
        SDL_SetRenderDrawColor(ren, 57, 59, 64, 255);
        for (int gx = 0; gx < W; gx += 30) SDL_RenderDrawLine(ren, gx, 0, gx, H);
        for (int gy = 0; gy < H; gy += 30) SDL_RenderDrawLine(ren, 0, gy, W, gy);

        // Moving JetBrains-accent box
        SDL_Rect box{ x, y, 36, 36 };
        SDL_SetRenderDrawColor(ren, 33, 215, 137, 255);
        SDL_RenderFillRect(ren, &box);
        SDL_SetRenderDrawColor(ren, 53, 116, 240, 255);
        SDL_RenderDrawRect(ren, &box);

        SDL_RenderPresent(ren);

        x += vx; y += vy;
        if (x <= 0 || x + 36 >= W) vx = -vx;
        if (y <= 0 || y + 36 >= H) vy = -vy;
        SDL_Delay(22);
    }

    SDL_DestroyRenderer(ren);
    SDL_DestroyWindow(win);
    SDL_Quit();
    std::cout << "SDL2 demo finished!\n";
    return 0;
}
"""
            )
        }

        val mathH = File(demo, "math_utils.h")
        if (!mathH.exists()) {
            mathH.writeText(
                """#pragma once

inline long long fibonacci(int n) {
    if (n <= 1) return n;
    long long a = 0, b = 1;
    for (int i = 2; i <= n; ++i) {
        long long c = a + b;
        a = b;
        b = c;
    }
    return b;
}
"""
            )
        }

        val cmake = File(demo, "CMakeLists.txt")
        if (!cmake.exists()) {
            cmake.writeText(
                """cmake_minimum_required(VERSION 3.20)
project(HelloCForge LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
add_executable(HelloCForge main.cpp)
"""
            )
        }
        return demo
    }

    fun listProjects(): List<File> {
        projectsRoot.mkdirs()
        return projectsRoot.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }

    fun createProject(name: String, template: String): File {
        val clean = name.trim().replace(Regex("[^A-Za-z0-9_-]"), "").ifEmpty { "Project_${System.currentTimeMillis() % 1000}" }
        val dir = File(projectsRoot, clean).apply { mkdirs() }
        when (template) {
            "C17 Standard" -> {
                File(dir, "main.c").writeText(
                    """#include <stdio.h>

int main(void) {
    printf("Hello from C17 project %s!\n", "$clean");
    return 0;
}
"""
                )
                File(dir, "CMakeLists.txt").writeText(
                    """cmake_minimum_required(VERSION 3.20)
project($clean LANGUAGES C)
add_executable($clean main.c)
"""
                )
            }
            "SDL2 Touch Game" -> {
                File(dir, "main.cpp").writeText(
                    """#include <SDL2/SDL.h>
#include <iostream>
#include <cmath>

int main() {
    SDL_Init(SDL_INIT_VIDEO);
    const int W = 360, H = 200;
    SDL_Window* win = SDL_CreateWindow("$clean", 0, 0, W, H, SDL_WINDOW_SHOWN);
    SDL_Renderer* ren = SDL_CreateRenderer(win, -1, SDL_RENDERER_ACCELERATED);

    float bx = W / 2.0f, by = H / 2.0f, tx = bx, ty = by;
    std::cout << "Touch & drag on the Display tab to move the orb!\n" << std::flush;

    for (int f = 0; f < 600; ++f) {
        SDL_Event ev;
        while (SDL_PollEvent(&ev)) {
            if (ev.type == SDL_MOUSEBUTTONDOWN || ev.type == SDL_MOUSEMOTION) {
                tx = (float)ev.motion.x;
                ty = (float)ev.motion.y;
            }
        }
        bx += (tx - bx) * 0.18f;
        by += (ty - by) * 0.18f;

        SDL_SetRenderDrawColor(ren, 22, 24, 28, 255);
        SDL_RenderClear(ren);

        SDL_SetRenderDrawColor(ren, 53, 116, 240, 255);
        SDL_RenderDrawLine(ren, (int)bx, (int)by, (int)tx, (int)ty);

        SDL_Rect orb{ (int)bx - 14, (int)by - 14, 28, 28 };
        SDL_SetRenderDrawColor(ren, 87, 150, 92, 255);
        SDL_RenderFillRect(ren, &orb);
        SDL_SetRenderDrawColor(ren, 223, 225, 229, 255);
        SDL_RenderDrawRect(ren, &orb);

        SDL_RenderPresent(ren);
        SDL_Delay(20);
    }

    SDL_DestroyRenderer(ren);
    SDL_DestroyWindow(win);
    SDL_Quit();
    return 0;
}
"""
                )
                File(dir, "CMakeLists.txt").writeText(
                    """cmake_minimum_required(VERSION 3.20)
project($clean LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
add_executable($clean main.cpp)
"""
                )
            }
            else -> { // C++17 Console
                File(dir, "main.cpp").writeText(
                    """#include <iostream>
#include <vector>

int main() {
    std::cout << "Hello from C++17 project $clean!\n";
    return 0;
}
"""
                )
                File(dir, "CMakeLists.txt").writeText(
                    """cmake_minimum_required(VERSION 3.20)
project($clean LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
add_executable($clean main.cpp)
"""
                )
            }
        }
        return dir
    }

    fun listFiles(dir: File): List<File> {
        val rootCanon = dir.canonicalPath
        return dir.walkTopDown()
            .onEnter { sub -> sub.canonicalPath == rootCanon || !sub.name.startsWith(".") }
            .filter { it.isFile && it.name != "compile_commands.json" && !it.name.startsWith(".") }
            .sortedBy { relativePath(dir, it).lowercase() }
            .toList()
    }

    fun relativePath(projectDir: File, file: File): String {
        val root = projectDir.canonicalPath
        return file.canonicalPath.removePrefix(root).removePrefix(File.separator).replace('\\', '/')
    }

    fun deleteProject(dir: File): Boolean {
        if (dir.parentFile?.canonicalPath != projectsRoot.canonicalPath) return false
        return dir.deleteRecursively()
    }

    fun createFile(dir: File, name: String): File {
        val f = File(dir, name)
        if (!f.exists()) {
            f.parentFile?.mkdirs()
            val template = when {
                name.endsWith(".cpp") -> "#include <iostream>\n\nint main() {\n    std::cout << \"Hello from $name!\\n\";\n    return 0;\n}\n"
                name.endsWith(".c") -> "#include <stdio.h>\n\nint main(void) {\n    printf(\"Hello from $name!\\n\");\n    return 0;\n}\n"
                name.endsWith(".h") || name.endsWith(".hpp") -> "#pragma once\n\n"
                else -> ""
            }
            f.writeText(template)
        }
        return f
    }
}
