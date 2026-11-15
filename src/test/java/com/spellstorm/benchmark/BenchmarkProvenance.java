package com.spellstorm.benchmark;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Captures repository provenance and a deterministic SHA-256 source/test fingerprint
 * BEFORE benchmark artifacts are written, avoiding self-referential hashing of the
 * generated report itself.
 */
public final class BenchmarkProvenance {

    private BenchmarkProvenance() {
    }

    public static Snapshot collect(Path repoRoot, Path excludedOutputPath) {
        Path normalizedRoot = repoRoot.toAbsolutePath().normalize();
        Path normalizedExcluded = excludedOutputPath != null
                ? excludedOutputPath.toAbsolutePath().normalize()
                : null;
        String excludedRelPath = toRelativePosix(normalizedRoot, normalizedExcluded);

        String branch = runGit(normalizedRoot, "rev-parse", "--abbrev-ref", "HEAD");
        if (branch.isEmpty()) {
            branch = "unknown";
        }
        String baseCommit = runGit(normalizedRoot, "rev-parse", "HEAD");
        if (baseCommit.isEmpty()) {
            baseCommit = "unknown";
        }
        String shortCommit = runGit(normalizedRoot, "rev-parse", "--short=7", "HEAD");
        if (shortCommit.isEmpty()) {
            shortCommit = baseCommit.length() >= 7 && !"unknown".equals(baseCommit)
                    ? baseCommit.substring(0, 7)
                    : "unknown";
        }

        List<String> dirtyPaths = collectDirtyPaths(normalizedRoot, excludedRelPath);
        boolean dirty = !dirtyPaths.isEmpty();

        List<Path> fingerprintedFiles = collectSourceAndTestFiles(normalizedRoot, normalizedExcluded);
        String sourceFingerprintSha256 = computeFilesSha256(normalizedRoot, fingerprintedFiles);

        return new Snapshot(
                branch,
                baseCommit,
                shortCommit,
                dirty,
                sourceFingerprintSha256,
                fingerprintedFiles.size(),
                dirtyPaths
        );
    }

    public static String formatMarkdownHeader(Snapshot snapshot,
                                              String timestampUtc,
                                              String testClassName) {
        Objects.requireNonNull(snapshot, "snapshot");
        StringBuilder sb = new StringBuilder();
        sb.append("# Milestone 4 Headless Simulation Timing & Memory Benchmark Report\n\n");
        sb.append("**Milestone**: Phase C Playable Prototype & Gate 2 Delivery  \n");
        sb.append(String.format(Locale.ROOT, "**Timestamp**: %s  \n", timestampUtc));
        sb.append(String.format(Locale.ROOT, "**Branch**: `%s`  \n", snapshot.getBranch()));
        sb.append(String.format(Locale.ROOT, "**Commit**: `%s`  \n", snapshot.getCommitDisplay()));
        sb.append(String.format(Locale.ROOT, "**Base Commit**: `%s`  \n", snapshot.getBaseCommit()));
        sb.append(String.format(Locale.ROOT, "**Working Tree Dirty**: `%s`  \n", snapshot.isDirty()));
        sb.append(String.format(Locale.ROOT,
                "**Source Fingerprint (SHA-256)**: `%s` (%d source/test/build files; report output excluded)  \n",
                snapshot.getSourceFingerprintSha256(),
                snapshot.getFingerprintedFileCount()));
        if (snapshot.isDirty() && !snapshot.getDirtyPaths().isEmpty()) {
            List<String> paths = snapshot.getDirtyPaths();
            int shown = Math.min(paths.size(), 12);
            String joined = String.join(", ", paths.subList(0, shown));
            if (paths.size() > shown) {
                joined = joined + ", ... (+" + (paths.size() - shown) + " more)";
            }
            sb.append(String.format(Locale.ROOT, "**Dirty Paths (excluding report)**: `%s`  \n", joined));
        }
        sb.append("**Simulated Viewport Target**: 1280x720 (60 Hz / 16.67 ms CPU simulation budget)  \n");
        sb.append(String.format(Locale.ROOT, "**Test Class**: `%s`  \n", testClassName));
        return sb.toString();
    }

    static List<Path> collectSourceAndTestFiles(Path repoRoot, Path excludedAbsolutePath) {
        List<Path> candidates = new ArrayList<>();
        Path buildGradle = repoRoot.resolve("build.gradle");
        if (Files.isRegularFile(buildGradle) && !buildGradle.toAbsolutePath().normalize().equals(excludedAbsolutePath)) {
            candidates.add(buildGradle);
        }
        addTreeFiles(repoRoot.resolve("src/main"), excludedAbsolutePath, candidates);
        addTreeFiles(repoRoot.resolve("src/test"), excludedAbsolutePath, candidates);
        candidates.sort(Comparator.comparing(p -> toRelativePosix(repoRoot, p.toAbsolutePath().normalize())));
        return candidates;
    }

    private static void addTreeFiles(Path root, Path excludedAbsolutePath, List<Path> out) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .map(p -> p.toAbsolutePath().normalize())
                    .filter(p -> !p.equals(excludedAbsolutePath))
                    .forEach(out::add);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to traverse " + root, e);
        }
    }

    static String computeFilesSha256(Path repoRoot, List<Path> sortedFiles) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Path file : sortedFiles) {
                Path normalized = file.toAbsolutePath().normalize();
                String rel = toRelativePosix(repoRoot, normalized);
                byte[] bytes = Files.readAllBytes(normalized);
                digest.update(rel.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Long.toString(bytes.length).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(bytes);
                digest.update((byte) '\n');
            }
            byte[] hash = digest.digest();
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException | IOException e) {
            throw new IllegalStateException("Failed to compute source fingerprint SHA-256", e);
        }
    }

    private static List<String> collectDirtyPaths(Path repoRoot, String excludedRelPath) {
        String rawStatus = runGit(repoRoot, "status", "--porcelain=v1", "--untracked-files=all");
        if (rawStatus.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> dirty = new ArrayList<>();
        String[] lines = rawStatus.split("\\R");
        for (String line : lines) {
            if (line.length() < 4) {
                continue;
            }
            String pathPart = line.substring(3).trim();
            int renameArrow = pathPart.indexOf(" -> ");
            String currentPath = renameArrow >= 0 ? pathPart.substring(renameArrow + 4) : pathPart;
            currentPath = unquoteGitPath(currentPath);
            if (excludedRelPath != null && excludedRelPath.equals(currentPath)) {
                continue;
            }
            dirty.add(currentPath);
        }
        Collections.sort(dirty);
        return dirty;
    }

    private static String unquoteGitPath(String path) {
        if (path.length() >= 2 && path.startsWith("\"") && path.endsWith("\"")) {
            return path.substring(1, path.length() - 1);
        }
        return path;
    }

    private static String toRelativePosix(Path root, Path target) {
        if (root == null || target == null) {
            return null;
        }
        if (!target.startsWith(root)) {
            return null;
        }
        return root.relativize(target).toString().replace('\\', '/');
    }

    private static String runGit(Path repoRoot, String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.add("-C");
        cmd.add(repoRoot.toString());
        Collections.addAll(cmd, args);
        try {
            Process p = new ProcessBuilder(cmd).start();
            ByteArrayOutputStream stdout = new ByteArrayOutputStream();
            p.getInputStream().transferTo(stdout);
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return "";
            }
            if (p.exitValue() == 0) {
                return stdout.toString(StandardCharsets.UTF_8).replaceAll("\\R+$", "");
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    public static final class Snapshot {
        private final String branch;
        private final String baseCommit;
        private final String shortCommit;
        private final boolean dirty;
        private final String sourceFingerprintSha256;
        private final int fingerprintedFileCount;
        private final List<String> dirtyPaths;

        public Snapshot(String branch,
                        String baseCommit,
                        String shortCommit,
                        boolean dirty,
                        String sourceFingerprintSha256,
                        int fingerprintedFileCount,
                        List<String> dirtyPaths) {
            this.branch = branch;
            this.baseCommit = baseCommit;
            this.shortCommit = shortCommit;
            this.dirty = dirty;
            this.sourceFingerprintSha256 = sourceFingerprintSha256;
            this.fingerprintedFileCount = fingerprintedFileCount;
            this.dirtyPaths = dirtyPaths != null
                    ? Collections.unmodifiableList(new ArrayList<>(dirtyPaths))
                    : Collections.emptyList();
        }

        public String getBranch() { return branch; }
        public String getBaseCommit() { return baseCommit; }
        public String getShortCommit() { return shortCommit; }
        public boolean isDirty() { return dirty; }
        public String getSourceFingerprintSha256() { return sourceFingerprintSha256; }
        public int getFingerprintedFileCount() { return fingerprintedFileCount; }
        public List<String> getDirtyPaths() { return dirtyPaths; }

        public String getCommitDisplay() {
            return dirty ? shortCommit + "+working-tree" : shortCommit;
        }
    }
}
