package com.warehouse.ledger;

import com.warehouse.exception.WarehouseManagementException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Gerçek işlemleri çakıştıran testlerin iş parçacığı işleri ve bekleme süreleri. */
final class LedgerRaces {

    /** Kilit varken ikinci iş parçacığı buluşmaya gelemez; birincisi bu kadar bekleyip devam eder. */
    private static final long RENDEZVOUS_MILLIS = 500;
    /** Bekleyen iş parçacığının kilide dayanması için tanınan süre. */
    private static final long BLOCKED_MILLIS = 300;
    private static final long ARRIVAL_MILLIS = 5_000;

    private LedgerRaces() {
    }

    /** Geldiğini bildirir ve ötekini bekler; öteki gelemiyorsa süre dolunca devam eder. */
    static void meet(CountDownLatch latch) {
        latch.countDown();
        await(latch, RENDEZVOUS_MILLIS);
    }

    /** İki çağrıyı aynı anda, aynı yönetici olarak yapar. */
    static List<Object> race(String admin, Supplier<Object> first, Supplier<Object> second) {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<CompletableFuture<Object>> calls = List.of(first, second).stream()
                    .map(call -> CompletableFuture.supplyAsync(() -> attempt(admin, "ADMIN", call), pool))
                    .toList();
            return calls.stream().map(CompletableFuture::join).toList();
        } finally {
            pool.shutdown();
        }
    }

    /**
     * Bir işlem kilidi alır, {@code writer} kilide dayanınca değişikliği yapıp bitirir.
     *
     * @param onArrival verileni, yazan kilidin hemen önüne gelince çalıştıracak kurulum
     * @param writer    kendi iş parçacığında çalışır; oturumunu {@link #attempt} ile açar
     * @return yazanın sonucu
     */
    static Object whileHolding(PlatformTransactionManager transactionManager, Runnable lock,
                               Consumer<Runnable> onArrival, Supplier<Object> writer, Runnable change) {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            return new TransactionTemplate(transactionManager).execute(status -> {
                lock.run();
                CountDownLatch arrived = new CountDownLatch(1);
                onArrival.accept(arrived::countDown);
                CompletableFuture<Object> waiting = CompletableFuture.supplyAsync(writer, pool);
                assertThat(await(arrived, ARRIVAL_MILLIS)).as("yazan kilide gelmeli").isTrue();
                await(new CountDownLatch(1), BLOCKED_MILLIS);
                assertThat(waiting).as("yazan kilidi beklemeli").isNotDone();
                change.run();
                return waiting;
            }).join();
        } finally {
            pool.shutdown();
        }
    }

    /** Sonuç ya dönen değerdir ya da reddin hata kodu. */
    static Object attempt(String username, String role, Supplier<Object> call) {
        LedgerTestBase.login(username, role);
        try {
            return call.get();
        } catch (WarehouseManagementException e) {
            return e.getErrorCode();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static boolean await(CountDownLatch latch, long millis) {
        try {
            return latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
