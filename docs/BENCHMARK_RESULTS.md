# Milestone 4 Headless Simulation Timing & Memory Benchmark Report

**Milestone**: Phase C Playable Prototype & Gate 2 Delivery  
**Timestamp**: 2026-11-29T00:04:11Z  
**Branch**: `feature/infinite-world`  
**Commit**: `997138a+working-tree`  
**Base Commit**: `997138a5877b2b519ef0356f2b2e0fbfbaa9515e`  
**Working Tree Dirty**: `true`  
**Source Fingerprint (SHA-256)**: `969763f725062bbea866335e9b32c3f6e43c438564444613e4ce9f9573fe5836` (212 source/test/build files; report output excluded)  
**Dirty Paths (excluding report)**: `AGENTS.md, docs/handoffs/ANTIGRAVITY_MAP_ART_MA2_RESPONSE.md, docs/handoffs/ANTIGRAVITY_MAP_ART_MA2_TEAMWORK.md, docs/handoffs/ANTIGRAVITY_MAP_ART_MA3_FOLLOWUP.md, docs/handoffs/ANTIGRAVITY_MAP_ART_MA3_FOLLOWUP_RESPONSE.md, docs/handoffs/ANTIGRAVITY_MAP_ART_MA3_INTEGRATION.md, docs/handoffs/ANTIGRAVITY_MAP_ART_MA3_RESPONSE.md, docs/handoffs/ANTIGRAVITY_MAP_ART_REV3_FOLLOWUP.md, docs/handoffs/ANTIGRAVITY_MAP_ART_REV3_FOLLOWUP_RESPONSE.md, docs/handoffs/ANTIGRAVITY_MAP_ART_REWORK.md, docs/handoffs/ANTIGRAVITY_MAP_ASSET_PASS.md, docs/handoffs/ANTIGRAVITY_MAP_ASSET_RESPONSE.md, ... (+1343 more)`  
**Simulated Viewport Target**: 1280x720 (60 Hz / 16.67 ms CPU simulation budget)  
**Test Class**: `com.spellstorm.benchmark.InfiniteWorldPerformanceBenchmarkTest`  
**Scope & Limitation**: Pure CPU simulation + JVM heap benchmark under LibGDX `HeadlessApplication` + Mock `GL20`. Does **NOT** measure OpenGL GPU renderer FPS, VRAM, audio hardware, window VSync, or human input loop (`Chưa xác nhận` outside live LWJGL3 runtime).  

## 1. Executive Summary (Headless CPU Simulation & Heap)

| Metric | Target Budget | Measured Value | Headroom / Margin | Benchmark Check |
|---|---|---|---|---|
| **Average CPU Sim Step** | < 16.67 ms (60 Hz budget) | **0.039 ms** (25906.3 sim-steps/s CPU) | **+99.8%** | **PASS** |
| **95th Percentile (P95)** | < 14.00 ms | **0.075 ms** | **+99.5%** | **PASS** |
| **99th Percentile (P99)** | < 16.60 ms | **0.112 ms** | **+99.3%** | **PASS** |
| **Resident JVM Heap** | < 60.0 MB | **9.35 MB** | **+50.7 MB** | **PASS** |
| **Active Chunk Cache Size** | <= 64 chunks | **64 chunks** | Within capacity | **PASS** |
| **Exploration Distance** | >= 20 chunks | **20 chunks** | Multi-quadrant | **PASS** |
| **Floating Origin Rebases** | >= 5 shifts | **19 shifts** | Zero-glitch shifts | **PASS** |

## 2. Simulation Step Latency Percentiles (1,800 Steps / 30.0 Simulated Seconds)

| Percentile | CPU Step Duration (ms) | Headless CPU Throughput (steps/s) |
|---|---|---|
| Minimum (Best) | 0.007 ms | 145921.5 steps/s |
| P50 (Median) | 0.024 ms | 41638.9 steps/s |
| P90 | 0.058 ms | 17325.0 steps/s |
| P95 (Upper SLA) | 0.075 ms | 13323.9 steps/s |
| P99 (Tail Latency) | 0.112 ms | 8909.2 steps/s |
| Maximum (Worst) | 1.827 ms | 547.3 steps/s |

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
