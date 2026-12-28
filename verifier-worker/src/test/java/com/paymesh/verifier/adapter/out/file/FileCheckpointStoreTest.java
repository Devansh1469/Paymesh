package com.paymesh.verifier.adapter.out.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.paymesh.verifier.domain.Checkpoint;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileCheckpointStoreTest {

    private static final Checkpoint CHECKPOINT =
            new Checkpoint(42, 40, "123456789012345678", Instant.parse("2026-01-01T10:00:00Z"));

    @TempDir
    Path dir;

    @Test
    void aMissingFileMeansNoCheckpoint() {
        assertThat(new FileCheckpointStore(dir.resolve("none.properties")).load()).isEmpty();
    }

    @Test
    void aSavedCheckpointComesBackUnchanged() {
        FileCheckpointStore store = new FileCheckpointStore(dir.resolve("checkpoint.properties"));

        store.save(CHECKPOINT);

        assertThat(store.load()).contains(CHECKPOINT);
    }

    @Test
    void savingReplacesThePreviousCheckpoint() {
        FileCheckpointStore store = new FileCheckpointStore(dir.resolve("checkpoint.properties"));
        store.save(CHECKPOINT);

        Checkpoint newer = new Checkpoint(99, 97, "999", Instant.parse("2026-01-02T10:00:00Z"));
        store.save(newer);

        assertThat(store.load()).contains(newer);
    }

    @Test
    void missingDirectoriesAreCreated() {
        FileCheckpointStore store = new FileCheckpointStore(dir.resolve("a/b/checkpoint.properties"));

        store.save(CHECKPOINT);

        assertThat(store.load()).contains(CHECKPOINT);
    }

    @Test
    void savingLeavesNoTemporaryFilesBehind() throws IOException {
        FileCheckpointStore store = new FileCheckpointStore(dir.resolve("checkpoint.properties"));

        store.save(CHECKPOINT);
        store.save(CHECKPOINT);

        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.map(p -> p.getFileName().toString())).containsExactly("checkpoint.properties");
        }
    }

    @Test
    void aCorruptFileIsAnErrorNotAnEmptyCheckpoint() throws IOException {
        Path file = dir.resolve("checkpoint.properties");
        Files.writeString(file, "upToSeq=not-a-number\nentries=1\ndigest=1\ntakenAt=2026-01-01T10:00:00Z\n");

        assertThatThrownBy(() -> new FileCheckpointStore(file).load()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aFileMissingAFieldIsAnError() throws IOException {
        Path file = dir.resolve("checkpoint.properties");
        Files.writeString(file, "upToSeq=1\n");

        assertThatThrownBy(() -> new FileCheckpointStore(file).load()).isInstanceOf(IllegalStateException.class);
    }
}