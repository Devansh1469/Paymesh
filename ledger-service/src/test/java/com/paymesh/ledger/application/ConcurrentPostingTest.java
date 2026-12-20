package com.paymesh.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.paymesh.common.money.Money;
import com.paymesh.ledger.PostgresTestSupport;
import com.paymesh.ledger.domain.Account;
import com.paymesh.ledger.domain.AccountType;
import com.paymesh.ledger.domain.Posting;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable; // Represents a task that returns a result and may throw an exception.
import java.util.concurrent.CountDownLatch; // Makes threads wait until a specified number of operations are completed.
import java.util.concurrent.ExecutorService; // Manages and executes tasks using a pool of threads.
import java.util.concurrent.Executors; // Creates thread pools and executor services.
import java.util.concurrent.Future; // Represents the result of an asynchronous task.
import java.util.concurrent.TimeUnit; // Provides time units for specifying delays and timeouts.
import java.util.concurrent.atomic.AtomicInteger; // Provides thread-safe integer operations.
import org.junit.jupiter.api.Test; // Marks a method as a JUnit test case.
import org.springframework.beans.factory.annotation.Autowired; // Injects a Spring-managed dependency into a class.

/**
 * Hammers the ledger from many threads at once. Balances are derived, not stored, so there is
 * no read-modify-write to lose; these tests prove it, and prove the idempotency race is safe.
 */
class ConcurrentPostingTest extends PostgresTestSupport {

    private static final int THREADS = 16;
    private static final int ENTRIES_PER_THREAD = 50;

    @Autowired
    private LedgerService ledger;

    @Test
    void parallelPostingsKeepBalancesExactAndTheBooksBalanced() throws Exception {
        Account clearing = ledger.openAccount("psp-" + UUID.randomUUID(), AccountType.PSP_CLEARING);
        Account merchant = ledger.openAccount("m-" + UUID.randomUUID(), AccountType.MERCHANT);
        Account fee = ledger.openAccount("fee-" + UUID.randomUUID(), AccountType.PLATFORM_FEE);
        String run = UUID.randomUUID().toString();
        AtomicInteger workerIds = new AtomicInteger();

        runConcurrently(THREADS, () -> {
            int worker = workerIds.getAndIncrement();
            for (int i = 0; i < ENTRIES_PER_THREAD; i++) {
                ledger.post(split("load-%s-%d-%d".formatted(run, worker, i), clearing, merchant, fee));
            }
            return null;
        });

        long entries = (long) THREADS * ENTRIES_PER_THREAD;
        long clearingBalance = ledger.balance(clearing.id(), null).paise();
        long merchantBalance = ledger.balance(merchant.id(), null).paise();
        long feeBalance = ledger.balance(fee.id(), null).paise();

        assertThat(clearingBalance).isEqualTo(entries * 100);
        assertThat(merchantBalance).isEqualTo(entries * 98);
        assertThat(feeBalance).isEqualTo(entries * 2);
        // Money conservation: what the PSP owes us equals what we owe the merchant plus our fee income.
        assertThat(clearingBalance).isEqualTo(merchantBalance + feeBalance);
    }

    @Test
    void sameReferenceRacedByManyThreadsIsRecordedOnce() throws Exception {
        Account clearing = ledger.openAccount("psp-" + UUID.randomUUID(), AccountType.PSP_CLEARING);
        Account merchant = ledger.openAccount("m-" + UUID.randomUUID(), AccountType.MERCHANT);
        Account fee = ledger.openAccount("fee-" + UUID.randomUUID(), AccountType.PLATFORM_FEE);
        String reference = "race-" + UUID.randomUUID();

        List<PostingResult> results =
                runConcurrently(THREADS, () -> ledger.post(split(reference, clearing, merchant, fee)));

        assertThat(results).filteredOn(PostingResult::created).hasSize(1);
        assertThat(results.stream().map(r -> r.entry().id()).distinct()).hasSize(1);
        assertThat(ledger.balance(clearing.id(), null).paise()).isEqualTo(100);
    }

    // 100 paise collected: 98 to the merchant, 2 fee.
    private static PostEntryCommand split(String reference, Account clearing, Account merchant, Account fee) {
        return new PostEntryCommand(reference, "split", List.of(
                Posting.debit(clearing.id(), Money.ofPaise(100)),
                Posting.credit(merchant.id(), Money.ofPaise(98)),
                Posting.credit(fee.id(), Money.ofPaise(2))));
    }

    /** All workers are released together, so they genuinely overlap instead of running in sequence. */
    private static <T> List<T> runConcurrently(int threads, Callable<T> task) throws Exception {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.call();
                }));
            }
            ready.await();
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS)); // rethrows any worker failure
            }
            return results;
        }
    }
}