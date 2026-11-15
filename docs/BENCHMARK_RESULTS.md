# Milestone 4 Headless Simulation Timing & Memory Benchmark Report

**Milestone**: Phase C Playable Prototype & Gate 2 Delivery  
**Timestamp**: 2026-11-15T17:04:06Z  
**Branch**: `feature/infinite-world`  
**Commit**: `aa03a80+working-tree`  
**Base Commit**: `aa03a80d0b9de1590439dc1917aea571985b85db`  
**Working Tree Dirty**: `true`  
**Source Fingerprint (SHA-256)**: `f0e9240ab0ab23fe24399eed14b2b832bdff24adbe2b90fdcbbe8c63133dc93c` (190 source/test/build files; report output excluded)  
**Dirty Paths (excluding report)**: `AGENTS.md, README.md, docs/handoffs/ANTIGRAVITY_NEXT.md, docs/handoffs/ANTIGRAVITY_NEXT_ROUND2.md, docs/handoffs/ANTIGRAVITY_RESPONSE.md, docs/handoffs/USER_GATE2_ACCEPTANCE.md, docs/reviews/CODEX_GATE2_REVIEW_ROUND2.md, docs/reviews/CODEX_ROUND2_CANDIDATE.json, docs/reviews/GATE2_POST_AA03A80_REVIEW.md, docs/reviews/USER_GATE2_CHECKLIST.md, docs/reviews/evidence/2026-11-15/infinite_15s_sustained.png, docs/reviews/evidence/2026-11-15/infinite_1600x900.png, ... (+27 more)`  
**Simulated Viewport Target**: 1280x720 (60 Hz / 16.67 ms CPU simulation budget)  
**Test Class**: `com.spellstorm.benchmark.InfiniteWorldPerformanceBenchmarkTest`  
**Scope & Limitation**: Pure CPU simulation + JVM heap benchmark under LibGDX `HeadlessApplication` + Mock `GL20`. Does **NOT** measure OpenGL GPU renderer FPS, VRAM, audio hardware, window VSync, or human input loop (`Chưa xác nhận` outside live LWJGL3 runtime).  

## 1. Executive Summary (Headless CPU Simulation & Heap)

| Metric | Target Budget | Measured Value | Headroom / Margin | Benchmark Check |
|---|---|---|---|---|
| **Average CPU Sim Step** | < 16.67 ms (60 Hz budget) | **0.038 ms** (26147.8 sim-steps/s CPU) | **+99.8%** | **PASS** |
| **95th Percentile (P95)** | < 14.00 ms | **0.067 ms** | **+99.5%** | **PASS** |
| **99th Percentile (P99)** | < 16.60 ms | **0.157 ms** | **+99.1%** | **PASS** |
| **Resident JVM Heap** | < 60.0 MB | **8.97 MB** | **+51.0 MB** | **PASS** |
| **Active Chunk Cache Size** | <= 64 chunks | **64 chunks** | Within capacity | **PASS** |
| **Exploration Distance** | >= 20 chunks | **20 chunks** | Multi-quadrant | **PASS** |
| **Floating Origin Rebases** | >= 5 shifts | **19 shifts** | Zero-glitch shifts | **PASS** |

## 2. Simulation Step Latency Percentiles (1,800 Steps / 30.0 Simulated Seconds)

| Percentile | CPU Step Duration (ms) | Headless CPU Throughput (steps/s) |
|---|---|---|
| Minimum (Best) | 0.011 ms | 91583.5 steps/s |
| P50 (Median) | 0.030 ms | 33601.0 steps/s |
| P90 | 0.051 ms | 19597.5 steps/s |
| P95 (Upper SLA) | 0.067 ms | 14831.1 steps/s |
| P99 (Tail Latency) | 0.157 ms | 6356.0 steps/s |
| Maximum (Worst) | 1.492 ms | 670.4 steps/s |

## 3. Workload Configuration

- **Simulated Camera & Zoom**: 1280x720 virtual viewport, GameCamera zoom 1.35x
- **Simulation Duration**: 1,800 continuous steps (30.0 seconds simulated time at dt = 16.667 ms)
- **Entities & Spawning**: 1 Player, 25 active combat enemies (Melee & Ranged) with AI navigation and crowd separation
- **Combat Load**: Continuous spell casting, projectile simulation and collision culling
- **Spatial Partitioning**: Two-tier chunk-local obstacle spatial grids, camera frustum queries, and Y-depth sorting
- **Floating-Origin Shifts**: Centralized 1024px chunk-span rebase shifts dispatched across all simulation components

## 4. System Environment & Measurement Boundary

- **OS**: Linux (amd64)
- **JVM**: Java 21.0.13 (Eclipse Adoptium)
- **Framework**: LibGDX 1.13.1 (HeadlessApplication + Mock GL20 Context)
- **Measured Here**: CPU simulation step duration, JVM resident heap after GC settle, chunk cache bounds, and origin rebases.
- **Not Measured Here (`Chưa xác nhận`)**: OpenGL GPU FPS, SpriteBatch/ShapeRenderer draw overhead, VRAM usage, window resize flicker, and real desktop VSync pacing.

## 5. Verification Command

```bash
./gradlew test --tests "com.spellstorm.benchmark.InfiniteWorldPerformanceBenchmarkTest" --console=plain
```
