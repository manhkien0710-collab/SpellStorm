# Milestone 4 Headless Simulation Timing & Memory Benchmark Report

**Milestone**: Phase C Playable Prototype & Gate 2 Delivery  
**Timestamp**: 2026-11-15T19:13:47Z  
**Branch**: `feature/infinite-world`  
**Commit**: `4a30e21+working-tree`  
**Base Commit**: `4a30e21fd9892fdc97efb9fac721cd3a92d88041`  
**Working Tree Dirty**: `true`  
**Source Fingerprint (SHA-256)**: `502e22f3b5f50e7b7d9e8cc763d63a0c090a25416bcce17ec27c06f591b01651` (194 source/test/build files; report output excluded)  
**Dirty Paths (excluding report)**: `AGENTS.md, docs/handoffs/ANTIGRAVITY_NEXT.md, docs/handoffs/ANTIGRAVITY_NEXT_ROUND2.md, docs/handoffs/ANTIGRAVITY_NEXT_ROUND3.md, docs/handoffs/ANTIGRAVITY_PHASE_D_RESPONSE.md, docs/handoffs/ANTIGRAVITY_PHASE_D_REVIEW_FOLLOWUP.md, docs/handoffs/ANTIGRAVITY_PHASE_D_START.md, docs/handoffs/ANTIGRAVITY_RESPONSE.md, docs/handoffs/ANTIGRAVITY_RESPONSE_ROUND2.md, docs/handoffs/ANTIGRAVITY_RESPONSE_ROUND3.md, docs/handoffs/USER_GATE2_ACCEPTANCE.md, docs/reviews/CANDIDATE_ROUND2_26ad4186fb5d.json, ... (+58 more)`  
**Simulated Viewport Target**: 1280x720 (60 Hz / 16.67 ms CPU simulation budget)  
**Test Class**: `com.spellstorm.benchmark.InfiniteWorldPerformanceBenchmarkTest`  
**Scope & Limitation**: Pure CPU simulation + JVM heap benchmark under LibGDX `HeadlessApplication` + Mock `GL20`. Does **NOT** measure OpenGL GPU renderer FPS, VRAM, audio hardware, window VSync, or human input loop (`Chưa xác nhận` outside live LWJGL3 runtime).  

## 1. Executive Summary (Headless CPU Simulation & Heap)

| Metric | Target Budget | Measured Value | Headroom / Margin | Benchmark Check |
|---|---|---|---|---|
| **Average CPU Sim Step** | < 16.67 ms (60 Hz budget) | **0.033 ms** (30748.0 sim-steps/s CPU) | **+99.8%** | **PASS** |
| **95th Percentile (P95)** | < 14.00 ms | **0.029 ms** | **+99.8%** | **PASS** |
| **99th Percentile (P99)** | < 16.60 ms | **0.153 ms** | **+99.1%** | **PASS** |
| **Resident JVM Heap** | < 60.0 MB | **9.01 MB** | **+51.0 MB** | **PASS** |
| **Active Chunk Cache Size** | <= 64 chunks | **64 chunks** | Within capacity | **PASS** |
| **Exploration Distance** | >= 20 chunks | **20 chunks** | Multi-quadrant | **PASS** |
| **Floating Origin Rebases** | >= 5 shifts | **19 shifts** | Zero-glitch shifts | **PASS** |

## 2. Simulation Step Latency Percentiles (1,800 Steps / 30.0 Simulated Seconds)

| Percentile | CPU Step Duration (ms) | Headless CPU Throughput (steps/s) |
|---|---|---|
| Minimum (Best) | 0.016 ms | 62065.5 steps/s |
| P50 (Median) | 0.022 ms | 45668.4 steps/s |
| P90 | 0.026 ms | 38318.6 steps/s |
| P95 (Upper SLA) | 0.029 ms | 33995.1 steps/s |
| P99 (Tail Latency) | 0.153 ms | 6525.4 steps/s |
| Maximum (Worst) | 1.635 ms | 611.8 steps/s |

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
