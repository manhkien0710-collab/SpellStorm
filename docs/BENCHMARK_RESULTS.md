# Milestone 4 Headless Simulation Timing & Memory Benchmark Report

**Milestone**: Phase C Playable Prototype & Gate 2 Delivery  
**Timestamp**: 2026-11-25T06:42:11Z  
**Branch**: `feature/infinite-world`  
**Commit**: `f67631c+working-tree`  
**Base Commit**: `f67631cda227ec8b0834ee23b9419794a78de92e`  
**Working Tree Dirty**: `true`  
**Source Fingerprint (SHA-256)**: `f9bbec20fb689f20e883d898df74dec2129aee9bfec2e024354cf0f43a4166ab` (198 source/test/build files; report output excluded)  
**Dirty Paths (excluding report)**: `AGENTS.md, docs/handoffs/ANTIGRAVITY_NEXT.md, docs/handoffs/ANTIGRAVITY_NEXT_ROUND2.md, docs/handoffs/ANTIGRAVITY_NEXT_ROUND3.md, docs/handoffs/ANTIGRAVITY_PHASE_D_FOLLOWUP_RESPONSE.md, docs/handoffs/ANTIGRAVITY_PHASE_D_RESPONSE.md, docs/handoffs/ANTIGRAVITY_PHASE_D_REVIEW_FOLLOWUP.md, docs/handoffs/ANTIGRAVITY_PHASE_D_START.md, docs/handoffs/ANTIGRAVITY_PHASE_E_FOLLOWUP_RESPONSE.md, docs/handoffs/ANTIGRAVITY_PHASE_E_RESPONSE.md, docs/handoffs/ANTIGRAVITY_PHASE_E_REVIEW_FOLLOWUP.md, docs/handoffs/ANTIGRAVITY_PHASE_E_START.md, ... (+86 more)`  
**Simulated Viewport Target**: 1280x720 (60 Hz / 16.67 ms CPU simulation budget)  
**Test Class**: `com.spellstorm.benchmark.InfiniteWorldPerformanceBenchmarkTest`  
**Scope & Limitation**: Pure CPU simulation + JVM heap benchmark under LibGDX `HeadlessApplication` + Mock `GL20`. Does **NOT** measure OpenGL GPU renderer FPS, VRAM, audio hardware, window VSync, or human input loop (`Chưa xác nhận` outside live LWJGL3 runtime).  

## 1. Executive Summary (Headless CPU Simulation & Heap)

| Metric | Target Budget | Measured Value | Headroom / Margin | Benchmark Check |
|---|---|---|---|---|
| **Average CPU Sim Step** | < 16.67 ms (60 Hz budget) | **0.053 ms** (18801.8 sim-steps/s CPU) | **+99.7%** | **PASS** |
| **95th Percentile (P95)** | < 14.00 ms | **0.087 ms** | **+99.4%** | **PASS** |
| **99th Percentile (P99)** | < 16.60 ms | **0.160 ms** | **+99.0%** | **PASS** |
| **Resident JVM Heap** | < 60.0 MB | **9.14 MB** | **+50.9 MB** | **PASS** |
| **Active Chunk Cache Size** | <= 64 chunks | **64 chunks** | Within capacity | **PASS** |
| **Exploration Distance** | >= 20 chunks | **20 chunks** | Multi-quadrant | **PASS** |
| **Floating Origin Rebases** | >= 5 shifts | **19 shifts** | Zero-glitch shifts | **PASS** |

## 2. Simulation Step Latency Percentiles (1,800 Steps / 30.0 Simulated Seconds)

| Percentile | CPU Step Duration (ms) | Headless CPU Throughput (steps/s) |
|---|---|---|
| Minimum (Best) | 0.008 ms | 129132.2 steps/s |
| P50 (Median) | 0.041 ms | 24109.2 steps/s |
| P90 | 0.075 ms | 13276.5 steps/s |
| P95 (Upper SLA) | 0.087 ms | 11495.0 steps/s |
| P99 (Tail Latency) | 0.160 ms | 6232.8 steps/s |
| Maximum (Worst) | 2.415 ms | 414.1 steps/s |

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
