package com.paymesh.ledger.adapter.in.web;

import com.paymesh.common.money.Money;
import com.paymesh.ledger.application.Balance;
import com.paymesh.ledger.application.PostEntryCommand;
import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.Direction;
import com.paymesh.ledger.domain.JournalEntry;
import com.paymesh.ledger.domain.Posting;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Wire format. Kept apart from domain types so the API can evolve without touching the model.
 * Annotations give clients field-level 400s; the domain re-checks every rule regardless.
 */
public final class ApiModels {

    private ApiModels() {}

    public record OpenAccountRequest(
            @NotBlank @Size(max = 64) String ownerRef,
            @NotNull AccountType type) {}

    public record AccountResponse(UUID id, String ownerRef, AccountType type, Instant createdAt) {
        static AccountResponse from(Account account) { //This is a static factory/conversion method.takes an existing Account object and creates an AccountResponse from it.
            return new AccountResponse(account.id(), account.ownerRef(), account.type(), account.createdAt());
        }
    }

    public record PostingRequest(
            @NotNull UUID accountId,
            @NotNull Direction direction,
            @Positive long amountPaise) {}

    public record PostEntryRequest(
            // URL-safe, because the reference is also the path of GET /journal-entries/{reference}.
            @NotBlank @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9:._-]+") String reference,
            @NotBlank @Size(max = 255) String description,
            // The upper bound keeps a single request from becoming an unbounded transaction.
            @NotNull @Size(min = 2, max = 50) List<@NotNull @Valid PostingRequest> postings) {

        PostEntryCommand toCommand() {
            List<Posting> domainPostings = postings.stream()
                    .map(p -> new Posting(p.accountId(), p.direction(), Money.ofPaise(p.amountPaise())))
                    .toList();
            return new PostEntryCommand(reference, description, domainPostings);
        }
    }

    public record PostingResponse(UUID accountId, Direction direction, long amountPaise) {}

    public record JournalEntryResponse(
            UUID id, String reference, String description, Instant createdAt, List<PostingResponse> postings) {

        static JournalEntryResponse from(JournalEntry entry) {
            List<PostingResponse> lines = entry.postings().stream()
                    .map(p -> new PostingResponse(p.accountId(), p.direction(), p.amount().paise()))
                    .toList();
            return new JournalEntryResponse(
                    entry.id(), entry.reference(), entry.description(), entry.createdAt(), lines);
        }
    }

    public record BalanceResponse(UUID accountId, long balancePaise, Instant asOf) {
        static BalanceResponse from(Balance balance) {
            return new BalanceResponse(balance.accountId(), balance.paise(), balance.asOf());
        }
    }
}