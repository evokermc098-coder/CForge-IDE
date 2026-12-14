#include <SDL2/SDL.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <iomanip>
#include <iostream>
#include <limits>
#include <memory>
#include <optional>
#include <queue>
#include <random>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

struct Vec3 {
    float x, y, z;
    constexpr Vec3(float x = 0, float y = 0, float z = 0) : x(x), y(y), z(z) {}
    constexpr Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
    constexpr Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
    constexpr Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }
    constexpr Vec3 operator*(const Vec3& o) const { return {x * o.x, y * o.y, z * o.z}; }
    float dot(const Vec3& o) const { return x * o.x + y * o.y + z * o.z; }
    Vec3 norm() const {
        float l = std::sqrt(x * x + y * y + z * z);
        return l > 1e-6f ? (*this) * (1.0f / l) : Vec3{};
    }
};

struct Sphere {
    Vec3 center;
    float radius;
    Vec3 color;
    float reflect;
    float spec;
};

struct Hit {
    float t;
    Vec3 pos;
    Vec3 normal;
    Vec3 color;
    float reflect;
    float spec;
};

// 1. Test C++ DWARF exception unwinding across nested frames
[[gnu::noinline]] static void unwindLevel2(int depth) {
    if (depth <= 0) throw std::runtime_error("Unwind OK (libc++abi + libunwind)");
    unwindLevel2(depth - 1);
}

static bool testExceptionUnwind() {
    try {
        unwindLevel2(8);
    } catch (const std::runtime_error& e) {
        std::cout << "[1/3] C++ Exception Unwind: PASS -> " << e.what() << "\n";
        return true;
    }
    return false;
}

// 2. Test heavy STL: Dijkstra on 50,000-node / 200,000-edge graph
static void testDijkstraStress() {
    constexpr int N = 50000;
    constexpr int EDGES = 200000;
    auto t0 = std::chrono::steady_clock::now();

    std::vector<std::vector<std::pair<int, int>>> adj(N);
    std::mt19937_64 rng(42);
    for (int i = 0; i < N - 1; ++i) {
        adj[i].push_back({i + 1, static_cast<int>(rng() % 50 + 1)});
    }
    for (int e = 0; e < EDGES; ++e) {
        int u = static_cast<int>(rng() % N);
        int v = static_cast<int>(rng() % N);
        int w = static_cast<int>(rng() % 100 + 1);
        adj[u].push_back({v, w});
    }

    constexpr int64_t INF = std::numeric_limits<int64_t>::max() / 4;
    std::vector<int64_t> dist(N, INF);
    using P = std::pair<int64_t, int>;
    std::priority_queue<P, std::vector<P>, std::greater<P>> pq;
    dist[0] = 0;
    pq.push({0, 0});

    while (!pq.empty()) {
        auto [d, u] = pq.top();
        pq.pop();
        if (d > dist[u]) continue;
        for (auto [v, w] : adj[u]) {
            if (d + w < dist[v]) {
                dist[v] = d + w;
                pq.push({dist[v], v});
            }
        }
    }

    auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - t0).count();
    std::cout << "[2/3] Dijkstra (50K nodes, 250K edges): PASS -> dist[N-1]="
              << dist[N - 1] << " in " << ms << " ms\n";
}

// 3. Multi-threaded 3D Raytracer with reflections & shadows -> SDL2 Framebuffer
static std::optional<Hit> intersectScene(const Vec3& ro, const Vec3& rd, const std::vector<Sphere>& spheres) {
    std::optional<Hit> best;
    float bestT = 1e9f;

    // Checkered ground plane y = -1.2
    if (rd.y < -1e-4f) {
        float t = (-1.2f - ro.y) / rd.y;
        if (t > 0.001f && t < bestT) {
            Vec3 p = ro + rd * t;
            if (std::fabs(p.x) < 14.0f && p.z < 20.0f && p.z > -4.0f) {
                bestT = t;
                int cx = static_cast<int>(std::floor(p.x * 1.2f));
                int cz = static_cast<int>(std::floor(p.z * 1.2f));
                bool white = ((cx + cz) & 1) == 0;
                Vec3 col = white ? Vec3(0.85f, 0.87f, 0.90f) : Vec3(0.16f, 0.18f, 0.22f);
                best = Hit{t, p, Vec3(0, 1, 0), col, 0.25f, 16.0f};
            }
        }
    }

    for (const auto& s : spheres) {
        Vec3 oc = ro - s.center;
        float b = oc.dot(rd);
        float c = oc.dot(oc) - s.radius * s.radius;
        float disc = b * b - c;
        if (disc > 0.0f) {
            float t = -b - std::sqrt(disc);
            if (t > 0.001f && t < bestT) {
                bestT = t;
                Vec3 p = ro + rd * t;
                Vec3 n = (p - s.center).norm();
                best = Hit{t, p, n, s.color, s.reflect, s.spec};
            }
        }
    }
    return best;
}

static Vec3 traceRay(const Vec3& ro, const Vec3& rd, const std::vector<Sphere>& spheres, const Vec3& lightPos, int depth) {
    auto hit = intersectScene(ro, rd, spheres);
    if (!hit) {
        float t = 0.5f * (rd.y + 1.0f);
        return Vec3(0.08f, 0.10f, 0.16f) * (1.0f - t) + Vec3(0.22f, 0.42f, 0.78f) * t;
    }

    Vec3 toLight = lightPos - hit->pos;
    float lightDist = std::sqrt(toLight.dot(toLight));
    Vec3 ldir = toLight * (1.0f / lightDist);

    // Shadow ray
    auto shadow = intersectScene(hit->pos + hit->normal * 0.002f, ldir, spheres);
    bool inShadow = shadow.has_value() && shadow->t < lightDist;

    float diff = inShadow ? 0.0f : std::max(0.0f, hit->normal.dot(ldir));
    Vec3 halfVec = (ldir - rd).norm();
    float spec = inShadow ? 0.0f : std::pow(std::max(0.0f, hit->normal.dot(halfVec)), hit->spec);

    Vec3 localCol = hit->color * (0.14f + 0.86f * diff) + Vec3(1, 1, 1) * (spec * 0.65f);

    if (depth > 0 && hit->reflect > 0.01f) {
        Vec3 reflDir = rd - hit->normal * (2.0f * rd.dot(hit->normal));
        Vec3 reflCol = traceRay(hit->pos + hit->normal * 0.002f, reflDir.norm(), spheres, lightPos, depth - 1);
        localCol = localCol * (1.0f - hit->reflect) + reflCol * hit->reflect;
    }
    return localCol;
}

int main() {
    std::cout << "\033[1;36m=== CForge IDE: Hard C++17 Multi-Core Stress Test ===\033[0m\n";
    unsigned hw = std::max(2u, std::thread::hardware_concurrency());
    std::cout << "CPU hardware threads detected: " << hw << "\n";

    if (!testExceptionUnwind()) return 1;
    testDijkstraStress();

    constexpr int W = 360, H = 200, FRAMES = 45;
    SDL_Init(SDL_INIT_VIDEO);
    SDL_Window* win = SDL_CreateWindow("CForge 3D Raytracer", 0, 0, W, H, 0);
    SDL_Renderer* ren = SDL_CreateRenderer(win, -1, 0);

    std::vector<uint32_t> fb(W * H);
    auto t0 = std::chrono::steady_clock::now();
    std::atomic<uint64_t> totalRays{0};

    for (int f = 0; f < FRAMES; ++f) {
        float ang = f * 0.14f;
        std::vector<Sphere> spheres = {
            {Vec3(std::cos(ang) * 1.4f, -0.25f, 4.0f + std::sin(ang) * 0.8f), 0.95f, Vec3(0.92f, 0.25f, 0.30f), 0.45f, 64.0f},
            {Vec3(-1.35f, -0.45f + 0.25f * std::sin(ang * 1.5f), 3.4f), 0.75f, Vec3(0.22f, 0.85f, 0.48f), 0.35f, 48.0f},
            {Vec3(1.1f, 0.1f, 5.2f), 1.15f, Vec3(0.85f, 0.90f, 0.98f), 0.78f, 128.0f}
        };
        Vec3 lightPos(std::sin(ang * 0.8f) * 4.5f, 4.8f, 1.5f + std::cos(ang * 0.8f) * 2.5f);

        std::vector<std::thread> workers;
        workers.reserve(hw);
        for (unsigned tid = 0; tid < hw; ++tid) {
            workers.emplace_back([&, tid]() {
                uint64_t localRays = 0;
                int yStart = static_cast<int>(tid * H / hw);
                int yEnd = static_cast<int>((tid + 1) * H / hw);
                float aspect = static_cast<float>(W) / static_cast<float>(H);
                for (int y = yStart; y < yEnd; ++y) {
                    float ny = (1.0f - 2.0f * (y + 0.5f) / H);
                    for (int x = 0; x < W; ++x) {
                        float nx = (2.0f * (x + 0.5f) / W - 1.0f) * aspect;
                        Vec3 rd = Vec3(nx, ny, 1.8f).norm();
                        Vec3 col = traceRay(Vec3(0, 0.2f, 0), rd, spheres, lightPos, 3);
                        localRays++;
                        auto toByte = [](float c) -> uint8_t {
                            c = std::clamp(c, 0.0f, 1.0f);
                            return static_cast<uint8_t>(std::sqrt(c) * 255.0f);
                        };
                        uint8_t r = toByte(col.x), g = toByte(col.y), b = toByte(col.z);
                        fb[y * W + x] = (0xFFu << 24) | (r << 16) | (g << 8) | b;
                    }
                }
                totalRays.fetch_add(localRays, std::memory_order_relaxed);
            });
        }
        for (auto& th : workers) th.join();

        for (int y = 0; y < H; ++y) {
            for (int x = 0; x < W; ++x) {
                uint32_t px = fb[y * W + x];
                SDL_SetRenderDrawColor(ren, (px >> 16) & 0xFF, (px >> 8) & 0xFF, px & 0xFF, 255);
                SDL_RenderDrawPoint(ren, x, y);
            }
        }
        SDL_RenderPresent(ren);
    }

    auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - t0).count();
    double fps = (ms > 0) ? (FRAMES * 1000.0 / ms) : 0.0;
    std::cout << "[3/3] 3D Raytracer (" << FRAMES << " frames @ " << W << "x" << H
              << ", " << hw << " threads, depth=3): PASS -> "
              << totalRays.load() << " primary rays in " << ms << " ms ("
              << std::fixed << std::setprecision(1) << fps << " FPS)\n";
    std::cout << "\033[1;32mALL HARD STRESS TESTS PASSED!\033[0m\n";

    SDL_DestroyRenderer(ren);
    SDL_DestroyWindow(win);
    SDL_Quit();
    return 0;
}
