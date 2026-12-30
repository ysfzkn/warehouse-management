package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.BankDto;
import com.warehouse.dto.ledger.BankRequest;
import com.warehouse.dto.ledger.NamedItemDto;
import com.warehouse.entity.ledger.Bank;
import com.warehouse.repository.ledger.BankRepository;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static com.warehouse.service.ledger.LedgerChecks.found;
import static com.warehouse.service.ledger.LedgerChecks.invalid;
import static com.warehouse.service.ledger.LedgerChecks.uniqueName;

/** Banka tanımları. Silinmez, pasife alınır. Başlangıç bakiyesi yalnızca yöneticiye verilir. */
@Service
@Transactional(readOnly = true)
public class BankService {

    private static final Sort BY_ID = Sort.by("id");
    private static final Pattern TURKISH_IBAN = Pattern.compile("TR\\d{24}");
    private static final BigInteger IBAN_MODULUS = BigInteger.valueOf(97);
    /** Harfler IBAN hesabında A=10 … Z=35 sayılır. */
    private static final int LETTER_BASE = 36;
    private static final BigDecimal MAX_COMMISSION_RATE = BigDecimal.valueOf(50);

    private final LedgerAccess access;
    private final LedgerClock clock;
    private final BankRepository bankRepository;

    public BankService(LedgerAccess access, LedgerClock clock, BankRepository bankRepository) {
        this.access = access;
        this.clock = clock;
        this.bankRepository = bankRepository;
    }

    /** Pasifler de döner. Günlük yetkisi olup olmadığını çağıran denetler. */
    List<BankDto> list() {
        boolean admin = access.isAdmin();
        return bankRepository.findAll(BY_ID).stream().map(bank -> toDto(bank, admin)).toList();
    }

    @Transactional
    public BankDto create(BankRequest request) {
        access.requireAdmin();
        return save(new Bank(), request);
    }

    @Transactional
    public BankDto update(Long id, BankRequest request) {
        access.requireAdmin();
        return save(found(bankRepository.findById(id)), request);
    }

    /** Bütün denetimler geçmeden entity'ye dokunulmaz. */
    private BankDto save(Bank bank, BankRequest request) {
        String name = uniqueName(request.name(), bank.getId(), bankRepository.findAll().stream()
                .map(other -> new NamedItemDto(other.getId(), other.getName(), other.isActive())));
        String iban = validIban(request.iban());
        BigDecimal rate = validRate(request.commissionRate());
        requireValidOpening(request.openingBalance(), request.openingDate());

        bank.setName(name);
        bank.setActive(request.active() == null ? bank.isActive() : request.active());
        bank.setIban(iban);
        bank.setCommissionRate(rate);
        bank.setOpeningBalance(request.openingBalance() == null ? null
                : LedgerAmounts.scaled(request.openingBalance()));
        bank.setOpeningDate(request.openingDate());
        return toDto(bankRepository.save(bank), true);
    }

    private static String validIban(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String iban = raw.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        if (!TURKISH_IBAN.matcher(iban).matches() || !hasValidCheckDigits(iban)) {
            throw invalid("IBAN geçersiz. TR ile başlayan 26 karakteri bankadan aldığınız gibi yazın.");
        }
        return iban;
    }

    /** ISO 13616: ilk dört karakter sona alınır, harfler sayıya çevrilir, 97'ye bölümünden 1 kalır. */
    private static boolean hasValidCheckDigits(String iban) {
        StringBuilder digits = new StringBuilder();
        (iban.substring(4) + iban.substring(0, 4)).chars()
                .forEach(character -> digits.append(Character.digit(character, LETTER_BASE)));
        return new BigInteger(digits.toString()).mod(IBAN_MODULUS).equals(BigInteger.ONE);
    }

    private static BigDecimal validRate(BigDecimal rate) {
        if (rate == null) {
            return null;
        }
        if (rate.signum() < 0 || rate.compareTo(MAX_COMMISSION_RATE) > 0 || !LedgerAmounts.isStorable(rate)) {
            throw invalid("Kart kesinti oranı 0 ile 50 arasında ve en fazla iki ondalıklı olmalıdır. Oranı düzeltin.");
        }
        return LedgerAmounts.scaled(rate);
    }

    private void requireValidOpening(BigDecimal balance, LocalDate date) {
        if ((balance == null) != (date == null)) {
            throw invalid("Başlangıç bakiyesi ve tarihi birlikte yazılır. İkisini de doldurun ya da boş bırakın.");
        }
        if (balance == null) {
            return;
        }
        if (!LedgerAmounts.isStorable(balance)) {
            throw invalid("Başlangıç bakiyesi en fazla iki ondalıklı olabilir. Tutarı düzeltin.");
        }
        if (date.isAfter(clock.today())) {
            throw invalid("Başlangıç tarihi ileri bir tarih olamaz. Bugünü ya da geçmiş bir günü seçin.");
        }
    }

    private static BankDto toDto(Bank bank, boolean admin) {
        return new BankDto(bank.getId(), bank.getName(), bank.isActive(), bank.getIban(), bank.getCommissionRate(),
                admin ? bank.getOpeningBalance() : null, admin ? bank.getOpeningDate() : null);
    }
}
