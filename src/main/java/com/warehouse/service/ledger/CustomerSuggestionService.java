package com.warehouse.service.ledger;

import com.warehouse.dto.ledger.CustomerDto;
import com.warehouse.entity.Customer;
import com.warehouse.repository.CustomerRepository;
import com.warehouse.repository.ledger.LedgerEntryRepository;
import com.warehouse.repository.ledger.LedgerSpecifications;
import com.warehouse.util.TurkishText;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Stream;

/**
 * Müşteri adı önerisi: kişinin gördüğü, iptal edilmemiş satışlardan ve planlardan; yöneticiye ayrıca
 * sistemde kayıtlı müşterilerden. Kayıtlı müşteri listesi panelde de yalnızca yöneticiye açıktır.
 */
@Service
@Transactional(readOnly = true)
public class CustomerSuggestionService {

    private static final int MIN_LETTERS = 2;
    private static final int MAX_SUGGESTIONS = 8;
    /** Kayıtlı müşteri çok olsa da Günlük'e yazılmış adlara kalan yer. */
    private static final int MIN_WRITTEN = 4;

    private final LedgerAccess access;
    private final LedgerEntryRepository entryRepository;
    private final CustomerRepository customerRepository;

    public CustomerSuggestionService(LedgerAccess access, LedgerEntryRepository entryRepository,
                                     CustomerRepository customerRepository) {
        this.access = access;
        this.entryRepository = entryRepository;
        this.customerRepository = customerRepository;
    }

    /** Önce Günlük'e yazılmış adlar, en son yazılan başta; sonra kayıtlılar. İki harften kısa aramada boştur. */
    public List<CustomerDto> suggest(String q) {
        if (TurkishText.normalize(q).length() < MIN_LETTERS) {
            return List.of();
        }
        List<CustomerDto> registered = access.isAdmin() ? registered(q) : List.of();
        // Aynı kişi iki kez çıkmaz; telefonu da bilindiği için kayıtlı olanı kalır.
        List<CustomerDto> written = written(q).stream()
                .filter(person -> registered.stream().noneMatch(other -> isSamePerson(person, other)))
                .toList();
        int writtenShown = Math.max(MIN_WRITTEN, MAX_SUGGESTIONS - registered.size());
        return Stream.concat(written.stream().limit(writtenShown), registered.stream())
                .limit(MAX_SUGGESTIONS)
                .toList();
    }

    private List<CustomerDto> written(String q) {
        return entryRepository.findCustomers(access.visibleEntries().and(LedgerSpecifications.notCancelled())
                        .and(LedgerSpecifications.customerContaining(q)), MAX_SUGGESTIONS).stream()
                .map(customer -> new CustomerDto(customer.name(), customer.phone(), false))
                .toList();
    }

    private List<CustomerDto> registered(String q) {
        List<Customer> found = customerRepository.findBy(LedgerSpecifications.registeredCustomerContaining(q),
                query -> query.sortBy(Sort.by("firstName", "lastName", "id")).limit(MAX_SUGGESTIONS).all());
        return found.stream()
                .map(customer -> new CustomerDto(customer.getFullName(), customer.getPhone(), true))
                .toList();
    }

    /** Telefonu yazılmamış ya da aynı olan adaş aynı kişidir; telefonu farklıysa başkasıdır. */
    private static boolean isSamePerson(CustomerDto written, CustomerDto registered) {
        return TurkishText.normalize(written.name()).equals(TurkishText.normalize(registered.name()))
                && (written.phone() == null || TurkishText.phonesMatch(written.phone(), registered.phone()));
    }
}
