package com.spellstorm.benchmark;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("SS-019: Benchmark & Artifact Provenance Unit Tests")
public class BenchmarkProvenanceTest {

    @Test
    @DisplayName("formatMarkdownHeader accurately distinguishes clean vs dirty provenance snapshots")
    void testFormatMarkdownHeaderCleanVsDirty() {
        BenchmarkProvenance.Snapshot clean = new BenchmarkProvenance.Snapshot(
                "feature/infinite-world",
                "aa03a80d0b9de1590439dc1917aea571985b85db",
                "aa03a80",
                false,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                42,
                Collections.emptyList()
        );
        String cleanMd = BenchmarkProvenance.formatMarkdownHeader(
                clean, "2026-11-16T00:00:00Z", InfiniteWorldPerformanceBenchmarkTest.class.getName());

        assertTrue(cleanMd.contains("**Commit**: `aa03a80`"));
        assertFalse(cleanMd.contains("+working-tree"));
        assertTrue(cleanMd.contains("**Base Commit**: `aa03a80d0b9de1590439dc1917aea571985b85db`"));
        assertTrue(cleanMd.contains("**Working Tree Dirty**: `false`"));
        assertTrue(cleanMd.contains("**Source Fingerprint (SHA-256)**: `0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef` (42 source/test/build files; report output excluded)"));
        assertFalse(cleanMd.contains("**Dirty Paths"));

        BenchmarkProvenance.Snapshot dirty = new BenchmarkProvenance.Snapshot(
                "feature/infinite-world",
                "aa03a80d0b9de1590439dc1917aea571985b85db",
                "aa03a80",
                true,
                "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
                43,
                List.of("src/main/java/com/spellstorm/core/SpellStormGame.java")
        );
        String dirtyMd = BenchmarkProvenance.formatMarkdownHeader(
                dirty, "2026-11-16T00:01:00Z", InfiniteWorldPerformanceBenchmarkTest.class.getName());

        assertTrue(dirtyMd.contains("**Commit**: `aa03a80+working-tree`"));
        assertTrue(dirtyMd.contains("**Base Commit**: `aa03a80d0b9de1590439dc1917aea571985b85db`"));
        assertTrue(dirtyMd.contains("**Working Tree Dirty**: `true`"));
        assertTrue(dirtyMd.contains("**Dirty Paths (excluding report)**: `src/main/java/com/spellstorm/core/SpellStormGame.java`"));
    }

    @Test
    @DisplayName("BenchmarkProvenance.collect detects clean vs dirty tree in real git repo and excludes target report from self-hash")
    void testCollectCleanVsDirtyAndNonSelfReferentialExclusion(@TempDir Path tempRepo) throws Exception {
        Files.writeString(tempRepo.resolve("build.gradle"), "plugins { id 'java' }\n", StandardCharsets.UTF_8);
        Path mainFile = tempRepo.resolve("src/main/java/Demo.java");
        Path testFile = tempRepo.resolve("src/test/java/DemoTest.java");
        Path reportFile = tempRepo.resolve("docs/BENCHMARK_RESULTS.md");
        Files.createDirectories(mainFile.getParent());
        Files.createDirectories(testFile.getParent());
        Files.createDirectories(reportFile.getParent());
        Files.writeString(mainFile, "class Demo { int v = 1; }\n", StandardCharsets.UTF_8);
        Files.writeString(testFile, "class DemoTest {}\n", StandardCharsets.UTF_8);
        Files.writeString(reportFile, "# Initial Report\n", StandardCharsets.UTF_8);

        runCmd(tempRepo, "git", "init");
        runCmd(tempRepo, "git", "config", "user.name", "Test User");
        runCmd(tempRepo, "git", "config", "user.email", "test@example.com");
        runCmd(tempRepo, "git", "add", ".");
        runCmd(tempRepo, "git", "commit", "-m", "initial clean commit");

        BenchmarkProvenance.Snapshot cleanSnap = BenchmarkProvenance.collect(tempRepo, reportFile);
        assertFalse(cleanSnap.isDirty());
        assertEquals(cleanSnap.getShortCommit(), cleanSnap.getCommitDisplay());
        assertEquals(40, cleanSnap.getBaseCommit().length());
        assertEquals(64, cleanSnap.getSourceFingerprintSha256().length());
        assertEquals(3, cleanSnap.getFingerprintedFileCount());

        // Writing/updating the excluded report output must NOT mark provenance dirty or alter source fingerprint
        Files.writeString(reportFile, "# Updated Report Content " + System.nanoTime() + "\n", StandardCharsets.UTF_8);
        BenchmarkProvenance.Snapshot afterReportWrite = BenchmarkProvenance.collect(tempRepo, reportFile);
        assertFalse(afterReportWrite.isDirty(), "Excluded benchmark report modification must not self-dirty provenance");
        assertEquals(cleanSnap.getSourceFingerprintSha256(), afterReportWrite.getSourceFingerprintSha256(),
                "Source fingerprint must not be self-referential to report output");

        // Editing a production file must flip dirty=true, preserve baseCommit, and change source fingerprint
        Files.writeString(mainFile, "class Demo { int v = 2; }\n", StandardCharsets.UTF_8);
        BenchmarkProvenance.Snapshot dirtySnap = BenchmarkProvenance.collect(tempRepo, reportFile);
        assertTrue(dirtySnap.isDirty());
        assertEquals(cleanSnap.getBaseCommit(), dirtySnap.getBaseCommit());
        assertEquals(cleanSnap.getShortCommit() + "+working-tree", dirtySnap.getCommitDisplay());
        assertTrue(dirtySnap.getDirtyPaths().contains("src/main/java/Demo.java"));
        assertNotEquals(cleanSnap.getSourceFingerprintSha256(), dirtySnap.getSourceFingerprintSha256());
    }

    private static void runCmd(Path workDir, String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).directory(workDir.toFile()).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = p.waitFor();
        assertEquals(0, exit, "Command failed: " + String.join(" ", cmd) + "\n" + out);
    }
}
