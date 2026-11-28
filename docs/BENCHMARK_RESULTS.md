# Milestone 4 Headless Simulation Timing & Memory Benchmark Report

**Milestone**: Phase C Playable Prototype & Gate 2 Delivery  
**Timestamp**: 2026-11-27T15:59:14Z  
**Branch**: `feature/infinite-world`  
**Commit**: `1270a95+working-tree`  
**Base Commit**: `1270a95660affc8ad5d76e30506d5fe1880cc361`  
**Working Tree Dirty**: `true`  
**Source Fingerprint (SHA-256)**: `e0b9f07680cd458c93b6df1010b768c6950372f5b0f740e26c89aff9d6ad9a95` (208 source/test/build files; report output excluded)  
**Dirty Paths (excluding report)**: `AGENTS.md, assets/sources/map_art_pass/ma1/STYLE_BRIEF.md, assets/sources/map_art_pass/ma1/manifest.json, assets/sources/map_art_pass/ma1/ref_actors/melee_fiend.png, assets/sources/map_art_pass/ma1/ref_actors/spell_fire.png, assets/sources/map_art_pass/ma1/ref_actors/spell_ice.png, assets/sources/map_art_pass/ma1/ref_actors/wizard_idle_frame0.png, assets/sources/map_art_pass/ma1/rev1/forest_ground.json, assets/sources/map_art_pass/ma1/rev1/forest_prop_canopy_tree.json, assets/sources/map_art_pass/ma1/rev1/forest_prop_moss_stump.json, assets/sources/map_art_pass/ma1/rev1/forest_transitions.json, assets/sources/map_art_pass/ma1/rev1/scene_biome_junction_sample.json, ... (+1439 more)`  
**Simulated Viewport Target**: 1280x720 (60 Hz / 16.67 ms CPU simulation budget)  
**Test Class**: `com.spellstorm.benchmark.InfiniteWorldPerformanceBenchmarkTest`  
**Scope & Limitation**: Pure CPU simulation + JVM heap benchmark under LibGDX `HeadlessApplication` + Mock `GL20`. Does **NOT** measure OpenGL GPU renderer FPS, VRAM, audio hardware, window VSync, or human input loop (`Chưa xác nhận` outside live LWJGL3 runtime).  

## 1. Executive Summary (Headless CPU Simulation & Heap)

| Metric | Target Budget | Measured Value | Headroom / Margin | Benchmark Check |
|---|---|---|---|---|
| **Average CPU Sim Step** | < 16.67 ms (60 Hz budget) | **0.115 ms** (8695.6 sim-steps/s CPU) | **+99.3%** | **PASS** |
| **95th Percentile (P95)** | < 14.00 ms | **0.326 ms** | **+97.7%** | **PASS** |
| **99th Percentile (P99)** | < 16.60 ms | **0.639 ms** | **+96.1%** | **PASS** |
| **Resident JVM Heap** | < 60.0 MB | **9.28 MB** | **+50.7 MB** | **PASS** |
| **Active Chunk Cache Size** | <= 64 chunks | **64 chunks** | Within capacity | **PASS** |
| **Exploration Distance** | >= 20 chunks | **20 chunks** | Multi-quadrant | **PASS** |
| **Floating Origin Rebases** | >= 5 shifts | **19 shifts** | Zero-glitch shifts | **PASS** |

## 2. Simulation Step Latency Percentiles (1,800 Steps / 30.0 Simulated Seconds)

| Percentile | CPU Step Duration (ms) | Headless CPU Throughput (steps/s) |
|---|---|---|
| Minimum (Best) | 0.017 ms | 59322.5 steps/s |
| P50 (Median) | 0.036 ms | 27603.0 steps/s |
| P90 | 0.240 ms | 4171.8 steps/s |
| P95 (Upper SLA) | 0.326 ms | 3068.0 steps/s |
| P99 (Tail Latency) | 0.639 ms | 1564.6 steps/s |
| Maximum (Worst) | 7.001 ms | 142.8 steps/s |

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
