package com.spellstorm.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Objects;

/**
 * Local file store for Phase F.2 {@link WorldSaveSnapshot} files.
 *
 * <p>Guarantees crash-resilient atomic saves via a same-directory temporary sibling file,
 * full byte write + {@link FileChannel#force(boolean) fsync}, and {@link StandardCopyOption#ATOMIC_MOVE}
 * with {@link StandardCopyOption#REPLACE_EXISTING}, cleaning up only its own temp file on error so
 * prior valid save files and unrelated directory contents stay untouched.
 */
public final class WorldSaveStore {

    interface FileOperations {
        void ensureParentDirectory(Path parent) throws IOException;

        Path createSiblingTempFile(Path parent, String prefix, String suffix) throws IOException;

        void writeAllAndSync(Path tempFile, byte[] payload) throws IOException;

        void atomicReplace(Path tempFile, Path targetFile) throws IOException;

        void deleteIfExists(Path file) throws IOException;
    }

    static final FileOperations NIO_OPS = new FileOperations() {
        @Override
        public void ensureParentDirectory(Path parent) throws IOException {
            if (parent != null) {
                Files.createDirectories(parent);
            }
        }

        @Override
        public Path createSiblingTempFile(Path parent, String prefix, String suffix) throws IOException {
            return (parent != null)
                    ? Files.createTempFile(parent, prefix, suffix)
                    : Files.createTempFile(prefix, suffix);
        }

        @Override
        public void writeAllAndSync(Path tempFile, byte[] payload) throws IOException {
            try (FileChannel ch = FileChannel.open(tempFile,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buf = ByteBuffer.wrap(payload);
                while (buf.hasRemaining()) {
                    ch.write(buf);
                }
                ch.force(true);
            }
        }

        @Override
        public void atomicReplace(Path tempFile, Path targetFile) throws IOException {
            Files.move(tempFile, targetFile,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }

        @Override
        public void deleteIfExists(Path file) throws IOException {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        }
    };

    private final FileOperations fileOps;

    public WorldSaveStore() {
        this(NIO_OPS);
    }

    WorldSaveStore(FileOperations fileOps) {
        this.fileOps = Objects.requireNonNull(fileOps, "fileOps cannot be null");
    }

    /**
     * Atomically writes {@code snapshot} to {@code targetFile} without corrupting any
     * existing save file if encoding, writing, syncing, or atomic rename fails.
     */
    public WorldSaveResult save(Path targetFile, WorldSaveSnapshot snapshot) {
        if (targetFile == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PATH, null,
                    "Target save path cannot be null");
        }
        Path normalized = targetFile.toAbsolutePath().normalize();
        if (Files.isDirectory(normalized)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.IO_ERROR, normalized,
                    "Target save path points to a directory: " + normalized);
        }
        if (snapshot == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, normalized,
                    "WorldSaveSnapshot cannot be null");
        }

        WorldSaveResult preValidation = WorldSaveCodec.validateSnapshot(snapshot);
        if (!preValidation.isSuccess()) {
            return preValidation.withFilePath(normalized);
        }

        final byte[] encoded;
        try {
            encoded = WorldSaveCodec.encode(snapshot);
        } catch (RuntimeException e) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PAYLOAD, normalized,
                    "Failed to encode WorldSaveSnapshot: " + e.getMessage());
        }

        if (encoded.length > WorldSaveCodec.MAX_SAVE_FILE_BYTES) {
            return WorldSaveResult.failure(WorldSaveResult.Status.FILE_TOO_LARGE, normalized,
                    "Encoded save payload exceeds maximum " + WorldSaveCodec.MAX_SAVE_FILE_BYTES + " bytes");
        }

        WorldSaveResult decodePreflight = WorldSaveCodec.decode(encoded);
        if (!decodePreflight.isSuccess()) {
            return decodePreflight.withFilePath(normalized);
        }

        Path parent = normalized.getParent();
        Path fileNamePath = normalized.getFileName();
        String baseName = fileNamePath != null ? fileNamePath.toString() : "worldsave";
        String tmpPrefix = "." + sanitizeTempPrefix(baseName) + ".";

        Path tempSibling = null;
        try {
            fileOps.ensureParentDirectory(parent);
            tempSibling = fileOps.createSiblingTempFile(parent, tmpPrefix, ".tmp");
            fileOps.writeAllAndSync(tempSibling, encoded);
            fileOps.atomicReplace(tempSibling, normalized);
            return WorldSaveResult.success(snapshot, normalized,
                    "Saved " + snapshot.getChunks().size() + " sparse chunk delta(s) atomically");
        } catch (AtomicMoveNotSupportedException e) {
            return WorldSaveResult.failure(WorldSaveResult.Status.ATOMIC_MOVE_UNSUPPORTED, normalized,
                    "Atomic file replacement unsupported on target filesystem: " + e.getMessage());
        } catch (IOException e) {
            return WorldSaveResult.failure(WorldSaveResult.Status.IO_ERROR, normalized,
                    "I/O failure saving world file: " + e.getMessage());
        } finally {
            if (tempSibling != null) {
                try {
                    fileOps.deleteIfExists(tempSibling);
                } catch (IOException ignored) {
                    // Best-effort cleanup of our own temporary sibling file only
                }
            }
        }
    }

    /**
     * Reads and validates a local world save file without creating, repairing, or overwriting
     * anything on disk.
     */
    public WorldSaveResult load(Path saveFile) {
        if (saveFile == null) {
            return WorldSaveResult.failure(WorldSaveResult.Status.INVALID_PATH, null,
                    "Save file path cannot be null");
        }
        Path normalized = saveFile.toAbsolutePath().normalize();
        if (!Files.exists(normalized)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.NOT_FOUND, normalized,
                    "Save file does not exist: " + normalized);
        }
        if (Files.isDirectory(normalized)) {
            return WorldSaveResult.failure(WorldSaveResult.Status.IO_ERROR, normalized,
                    "Save path is a directory, expected regular file: " + normalized);
        }

        final long fileSize;
        try {
            fileSize = Files.size(normalized);
        } catch (IOException e) {
            return WorldSaveResult.failure(WorldSaveResult.Status.IO_ERROR, normalized,
                    "Unable to inspect save file size: " + e.getMessage());
        }
        if (fileSize > WorldSaveCodec.MAX_SAVE_FILE_BYTES) {
            return WorldSaveResult.failure(WorldSaveResult.Status.FILE_TOO_LARGE, normalized,
                    "Save file exceeds maximum size of " + WorldSaveCodec.MAX_SAVE_FILE_BYTES
                            + " bytes (actual=" + fileSize + ")");
        }

        final byte[] raw;
        try {
            raw = Files.readAllBytes(normalized);
        } catch (IOException e) {
            return WorldSaveResult.failure(WorldSaveResult.Status.IO_ERROR, normalized,
                    "Unable to read save file: " + e.getMessage());
        }

        WorldSaveResult decoded = WorldSaveCodec.decode(raw);
        return decoded.withFilePath(normalized);
    }

    private static String sanitizeTempPrefix(String name) {
        StringBuilder sb = new StringBuilder(Math.min(32, name.length()));
        for (int i = 0; i < name.length() && sb.length() < 32; i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        if (sb.length() < 3) {
            sb.append("sav");
        }
        return sb.toString();
    }
}
