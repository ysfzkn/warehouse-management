package com.warehouse.ledger;

import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.exception.ErrorCode;
import com.warehouse.exception.WarehouseManagementException;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.service.ledger.CashBalanceService;
import com.warehouse.service.ledger.LedgerEntryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.warehouse.enums.ledger.LedgerEntryType.CASH_OUT;
import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_RECEIVABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * "Kaydet"e iki kez basmak tek kayıt üretmeli, aynı anda iki para alma kasayı eksiye
 * düşürmemeli. İkisi de yalnızca gerçek işlemler çakışınca görünür: bu sınıf işlem açmaz,
 * yazdığını kendisi siler ve iki iş parçacığını işlemin ortasında buluşturur.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LedgerIdempotencyTest extends LedgerTestBase {

    private static final String USER = "yarisan-yonetici";
    /** Kilit varken ikinci iş parçacığı buluşmaya gelemez; birincisi bu kadar bekleyip devam eder. */
    private static final long RENDEZVOUS_MILLIS = 500;

    @Autowired
    private LedgerEntryService entryService;
    @SpyBean
    private CashBalanceService cashBalanceService;
    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;
    @Autowired
    private BankRepository bankRepository;

    private Branch merkez;
    private CashRegister kasa;
    private Bank bank;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Yarış mağazası");
        kasa = register(merkez, new BigDecimal("1000.00"));
        bank = new Bank();
        bank.setName("Yarış Bankası");
        bankRepository.save(bank);
    }

    @AfterEach
    void removeWhatWasCommitted() {
        ledgerEntryRepository.deleteAll(entries());
        cashRegisterRepository.delete(kasa);
        branchRepository.delete(merkez);
        bankRepository.delete(bank);
    }

    @Test
    void sameRequestIdCreatesOneEntry() {
        meetBeforeCommit();
        LedgerRequests request = cashOut("100").requestId(UUID.randomUUID());

        List<Object> outcomes = race(request, request);

        assertThat(entries()).hasSize(1);
        Long id = entries().get(0).getId();
        assertThat(outcomes).containsExactly(id, id);
    }

    /** Kasasız kayıtta sıraya sokan kilit yoktur; çifti yalnızca tekil kısıt yakalar. */
    @Test
    void sameRequestIdWithoutARegisterCreatesOneEntry() {
        CountDownLatch bothPastTheLookup = new CountDownLatch(2);
        when(clock.now()).thenAnswer(invocation -> {
            meet(bothPastTheLookup);
            return TODAY.atTime(12, 0);
        });
        LedgerRequests request = LedgerRequests.of(OPENING_RECEIVABLE).bank(bank.getId());

        List<Object> outcomes = race(request, request);

        assertThat(entries()).hasSize(1);
        Long id = entries().get(0).getId();
        assertThat(outcomes).containsExactly(id, id);
    }

    @Test
    void concurrentCashOutCannotOverdraw() {
        meetBeforeCommit();

        List<Object> outcomes = race(cashOut("700"), cashOut("700"));

        assertThat(outcomes).filteredOn(Long.class::isInstance).hasSize(1);
        assertThat(outcomes).filteredOn(ErrorCode.class::isInstance).containsExactly(ErrorCode.LEDGER_CASH_NEGATIVE);
        assertThat(entries()).hasSize(1);
    }

    /** Eksiye düşme denetimi geçildikten sonra, işlem bitmeden iki tarafı bekletir. */
    private void meetBeforeCommit() {
        CountDownLatch bothChecked = new CountDownLatch(2);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            meet(bothChecked);
            return null;
        }).when(cashBalanceService).assertNeverNegative(any(), any());
    }

    private static void meet(CountDownLatch latch) throws InterruptedException {
        latch.countDown();
        latch.await(RENDEZVOUS_MILLIS, TimeUnit.MILLISECONDS);
    }

    private LedgerRequests cashOut(String amount) {
        return LedgerRequests.of(CASH_OUT).register(kasa.getId()).amount(amount).description("Patron aldı");
    }

    /** Her sonuç ya kaydın numarasıdır ya da reddin hata kodu. */
    private List<Object> race(LedgerRequests first, LedgerRequests second) {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<CompletableFuture<Object>> calls = List.of(first, second).stream()
                    .map(request -> CompletableFuture.supplyAsync(() -> attempt(request), pool))
                    .toList();
            return calls.stream().map(CompletableFuture::join).toList();
        } finally {
            pool.shutdown();
        }
    }

    private Object attempt(LedgerRequests request) {
        login(USER, "ADMIN");
        try {
            return entryService.create(request.build()).id();
        } catch (WarehouseManagementException e) {
            return e.getErrorCode();
        } finally {
            logout();
        }
    }

    private List<LedgerEntry> entries() {
        return ledgerEntryRepository.findAll().stream()
                .filter(entry -> entry.getCreatedBy().equals(USER))
                .toList();
    }
}
