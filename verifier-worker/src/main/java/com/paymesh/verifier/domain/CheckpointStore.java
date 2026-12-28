package com.paymesh.verifier.domain;

import java.util.Optional;

/** Port for tamper evidence. It must live outside the ledger database. */
public interface CheckpointStore {

    /** @return empty only if no checkpoint exists; an unreadable one is an exception, never "empty" */
    Optional<Checkpoint> load();

    void save(Checkpoint checkpoint);
}