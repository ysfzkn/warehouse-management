package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.CustomerDto;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.TurkishText;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Müşteri adı önerisi: kişinin gördüğü, iptal edilmemiş satışlardan ve planlardan. */
@Service
@Transactional(readOnly = true)
public class CustomerSuggestionService {

    private static final int MIN_LETTERS = 2;
    private static final int MAX_SUGGESTIONS = 8;

    private final LedgerAccess access;
    private final LedgerEntryRepository entryRepository;

    public CustomerSuggestionService(LedgerAccess access, LedgerEntryRepository entryRepository) {
        this.access = access;
        this.entryRepository = entryRepository;
    }

    /** En son yazılan başta; iki harften kısa aramada boştur. */
    public List<CustomerDto> suggest(String q) {
        if (TurkishText.normalize(q).length() < MIN_LETTERS) {
            return List.of();
        }
        return entryRepository.findCustomers(access.visibleEntries().and(LedgerSpecifications.notCancelled())
                        .and(LedgerSpecifications.customerContaining(q)), MAX_SUGGESTIONS).stream()
                .map(customer -> new CustomerDto(customer.name(), customer.phone()))
                .toList();
    }
}
