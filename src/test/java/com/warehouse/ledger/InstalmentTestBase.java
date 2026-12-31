package com.warehouse.ledger;

import com.warehouse.dto.ledger.CancelRequest;
import com.warehouse.dto.ledger.DayClosingRequest;
import com.warehouse.dto.ledger.InstalmentRequest;
import com.warehouse.dto.ledger.LedgerEntryDto;
import com.warehouse.dto.ledger.PlanDetailDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.entity.ledger.Branch;
import com.warehouse.entity.ledger.CashRegister;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import com.warehouse.repository.ledger.BankRepository;
import com.warehouse.service.ledger.DayClosingService;
import com.warehouse.service.ledger.InstalmentQueryService;
import com.warehouse.service.ledger.InstalmentService;
import com.warehouse.service.ledger.LedgerEntryService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;

import static com.warehouse.enums.ledger.LedgerEntryType.INSTALMENT_COLLECTION;
import static com.warehouse.enums.ledger.LedgerEntryType.OPENING_INSTALMENT;
import static com.warehouse.enums.ledger.LedgerEntryType.SALE;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.CASH;
import static com.warehouse.enums.ledger.LedgerPaymentMethod.INSTALMENT;
import static org.mockito.Mockito.when;

/** İki mağazalı defter ve taksitli kayıtların kısa yazımı. */
abstract class InstalmentTestBase extends LedgerTestBase {

    protected static final LocalDate FIRST_DUE = LocalDate.of(2027, 1, 28);

    @Autowired
    protected LedgerEntryService entryService;
    @Autowired
    protected InstalmentService instalmentService;
    @Autowired
    protected InstalmentQueryService planService;
    @Autowired
    protected DayClosingService closingService;
    @Autowired
    protected BankRepository bankRepository;

    protected Branch merkez;
    protected Branch sube;
    protected CashRegister kasa;
    protected CashRegister subeKasa;
    protected Bank bank;

    @BeforeEach
    void setUpLedger() {
        merkez = branch("Merkez");
        sube = branch("Şube");
        kasa = register(merkez, new BigDecimal("1000.00"));
        subeKasa = register(sube, new BigDecimal("1000.00"));
        bank = bank("Deneme Bankası");
        login("admin", "ADMIN");
    }

    /** 12.000 satış, 2.000 nakit peşinat, 5 taksit × 2.000. */
    protected LedgerRequests saleWithDownPayment() {
        LedgerRequests sale = plannedSale("12000").down("2000", CASH, null);
        for (int month = 0; month < 5; month++) {
            sale.due(FIRST_DUE.plusMonths(month), "2000");
        }
        return sale;
    }

    /** Taksitleri test yazar. */
    protected LedgerRequests plannedSale(String amount) {
        return LedgerRequests.of(SALE).method(INSTALMENT).register(kasa.getId()).amount(amount)
                .customer("Ayşe Yılmaz", "0532 111 22 33");
    }

    protected LedgerRequests opening(String amount) {
        return LedgerRequests.of(OPENING_INSTALMENT).register(kasa.getId()).amount(amount)
                .customer("Eski Müşteri", null);
    }

    protected LedgerRequests collection(LedgerEntryDto plan, String amount) {
        return LedgerRequests.of(INSTALMENT_COLLECTION).plan(plan.id()).register(kasa.getId())
                .method(CASH).amount(amount);
    }

    /** Taksit planı olmayan müşteriden alınan para. */
    protected LedgerRequests unplannedCollection(String amount) {
        return LedgerRequests.of(INSTALMENT_COLLECTION).register(kasa.getId()).method(CASH).amount(amount)
                .customer("Murat Demir", "0532 000 00 12");
    }

    protected LedgerEntryDto create(LedgerRequests request) {
        return entryService.create(request.build());
    }

    /** Satıştan sonraki bir anda; peşinat, satışla aynı anda yazılmış olmasıyla tanınır. */
    protected LedgerEntryDto createLater(LedgerRequests request) {
        when(clock.now()).thenReturn(TODAY.atTime(15, 0));
        return create(request);
    }

    protected LedgerEntryDto cancel(LedgerEntryDto entry) {
        return entryService.cancel(entry.id(), new CancelRequest("Yanlış", entry.version()));
    }

    protected PlanDetailDto detail(LedgerEntryDto plan) {
        return planService.detail(plan.id());
    }

    protected void close(CashRegister register, String expected) {
        closingService.close(new DayClosingRequest(register.getId(), TODAY, new BigDecimal(expected),
                new BigDecimal(expected)));
    }

    protected Bank bank(String name) {
        Bank created = new Bank();
        created.setName(name);
        return bankRepository.save(created);
    }

    protected LedgerRequests cardSale(String amount) {
        return LedgerRequests.of(SALE).method(LedgerPaymentMethod.CARD).register(kasa.getId())
                .bank(bank.getId()).amount(amount);
    }

    protected static InstalmentRequest due(LocalDate date, String amount) {
        return new InstalmentRequest(date, new BigDecimal(amount));
    }

    protected static BigDecimal money(String amount) {
        return new BigDecimal(amount).setScale(2);
    }
}
