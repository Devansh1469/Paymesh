package com.paymesh.verifier.domain;

import java.time.Instant;

/** A digest of every entry up to a sequence number, taken when those entries had settled. */
public record Checkpoint(long upToSeq, long entries, String digest, Instant takenAt) {}