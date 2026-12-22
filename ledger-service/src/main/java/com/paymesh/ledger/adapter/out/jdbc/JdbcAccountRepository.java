package com.paymesh.ledger.adapter.out.jdbc;

import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountRepository;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.ConflictException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcAccountRepository implements AccountRepository {

    private final JdbcClient jdbc;

    JdbcAccountRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Account account) {
        int inserted = jdbc.sql("""
                        INSERT INTO accounts (id, owner_ref, type, created_at)
                        VALUES (:id, :ownerRef, :type, :createdAt)
                        ON CONFLICT (owner_ref, type) DO NOTHING
                        """)
                .param("id", account.id())
                .param("ownerRef", account.ownerRef())
                .param("type", account.type().name())
                .param("createdAt", Timestamps.toDb(account.createdAt()))
                .update();
        if (inserted == 0) {
            throw new ConflictException(
                    "%s account already exists for owner '%s'".formatted(account.type(), account.ownerRef()));
        }
    }

    @Override
    public Optional<Account> findById(UUID id) {
        return jdbc.sql("SELECT id, owner_ref, type, created_at FROM accounts WHERE id = :id")
                .param("id", id)
                .query(JdbcAccountRepository::map) //convert each database row into an Account object(JAVA can understand).
                .optional();
    }

    @Override
    public Set<UUID> findExistingIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Set.of(); //contains zero elements.
        }
        return new HashSet<>(jdbc.sql("SELECT id FROM accounts WHERE id IN (:ids)")
                .param("ids", ids)
                .query((rs, rowNum) -> rs.getObject("id", UUID.class)) //etrieves the id column and converts it into a Java UUID.
                .list());
    }

    @Override
    public Optional<Account> findByOwnerAndType(String ownerRef, AccountType type) {
        return jdbc.sql("""
                        SELECT id, owner_ref, type, created_at FROM accounts
                         WHERE owner_ref = :ownerRef AND type = :type
                        """)
                .param("ownerRef", ownerRef)
                .param("type", type.name())
                .query(JdbcAccountRepository::map)
                .optional();
    }

    private static Account map(ResultSet rs, int rowNum) throws SQLException {
        return new Account(
                rs.getObject("id", UUID.class),
                rs.getString("owner_ref"),
                AccountType.valueOf(rs.getString("type")),
                Timestamps.fromDb(rs, "created_at"));
    }
}