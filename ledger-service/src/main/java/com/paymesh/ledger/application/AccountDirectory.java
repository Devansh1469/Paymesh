package com.paymesh.ledger.application;

import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountRepository;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.ConflictException;
import java.time.Clock;
import org.springframework.stereotype.Component;

/** Finds an account, or opens it if this is the first time it is needed. Safe against concurrent callers. */
@Component
public class AccountDirectory {

    private final AccountRepository accounts;
    private final Clock clock;

    public AccountDirectory(AccountRepository accounts, Clock clock) {
        this.accounts = accounts;
        this.clock = clock;
    }

    /**
     * Uses the repository directly, not LedgerService.openAccount: a conflict caught here is an
     * ordinary lost race, and must not pass through a transactional proxy that would mark the
     * caller's whole transaction rollback-only.
     */
    public Account ensure(String ownerRef, AccountType type) {
        return accounts.findByOwnerAndType(ownerRef, type).orElseGet(() -> {
            Account account = Account.open(ownerRef, type, clock);
            try {
                accounts.insert(account);
                return account;
            } catch (ConflictException lostRace) {
                // Another booking created it between our lookup and our insert.
                return accounts.findByOwnerAndType(ownerRef, type).orElseThrow(
                        () -> new IllegalStateException(type + " account for '" + ownerRef + "' conflicts but cannot be found"));
            }
        });
    }
}