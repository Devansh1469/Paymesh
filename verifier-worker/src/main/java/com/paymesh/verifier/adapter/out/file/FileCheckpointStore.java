package com.paymesh.verifier.adapter.out.file;

import com.paymesh.verifier.domain.Checkpoint;
import com.paymesh.verifier.domain.CheckpointStore;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Optional;
import java.util.Properties;

/**
 * Keeps the checkpoint in a small file, written atomically so a crash never leaves half of one.
 * A file that cannot be read is an error and never "no checkpoint": silently starting over would
 * let someone erase the evidence by corrupting the file.
 */
public final class FileCheckpointStore implements CheckpointStore {

    private final Path file;

    public FileCheckpointStore(Path file) {
        this.file = file.toAbsolutePath();
    }

    @Override
    public Optional<Checkpoint> load() {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(file)) {
            Properties properties = new Properties();
            properties.load(in);
            return Optional.of(new Checkpoint(
                    Long.parseLong(required(properties, "upToSeq")),
                    Long.parseLong(required(properties, "entries")),
                    required(properties, "digest"),
                    Instant.parse(required(properties, "takenAt"))));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("cannot read the checkpoint file " + file, e);
        }
    }

    @Override
    public void save(Checkpoint checkpoint) {
        Properties properties = new Properties();
        properties.setProperty("upToSeq", Long.toString(checkpoint.upToSeq()));
        properties.setProperty("entries", Long.toString(checkpoint.entries()));
        properties.setProperty("digest", checkpoint.digest());
        properties.setProperty("takenAt", checkpoint.takenAt().toString());
        try {
            Files.createDirectories(file.getParent());
            Path temporary = Files.createTempFile(file.getParent(), "checkpoint", ".tmp");
            try (OutputStream out = Files.newOutputStream(temporary)) {
                properties.store(out, "ledger history checkpoint; delete only after restoring the ledger from a backup");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the checkpoint file " + file, e);
        }
    }

    private static String required(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null) {
            throw new IllegalStateException("missing " + key);
        }
        return value;
    }
}