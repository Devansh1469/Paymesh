package com.paymesh.ledger.domain;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Port: what the domain needs from account storage. Implemented by the JDBC adapter. */
public interface AccountRepository {

    /** @throws ConflictException if the owner already has an account of this type */
    void insert(Account account);

    Optional<Account> findById(UUID id);

    Optional<Account> findByOwnerAndType(String ownerRef, AccountType type);

    /** The subset of ids that exist, so callers can report every unknown account at once. */
    Set<UUID> findExistingIds(Collection<UUID> ids);
}