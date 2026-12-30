package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.LedgerEntry;
import com.warehouse.enums.ledger.LedgerEntryType;
import com.warehouse.enums.ledger.LedgerPaymentMethod;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.List;

/**
 * Süzülen hareketlerin veritabanında gruplanmış hâli. Listeyle aynı {@link Specification}
 * verilir; görünürlük ve süzgeç ikinci kez yazılmaz.
 */
public interface LedgerEntryAggregates {

    List<TypeSum> sumByTypeAndMethod(Specification<LedgerEntry> specification);

    /** Gider türü olmayan hareketler girmez. */
    List<CategorySum> sumByCategory(Specification<LedgerEntry> specification);

    /** Kaydı girenlerin adları, yinelenmeden ve ada göre. */
    List<String> findCreators(Specification<LedgerEntry> specification);

    /** Uyan hareket yoksa sıfır. */
    BigDecimal sumAmount(Specification<LedgerEntry> specification);

    /** Hareketlerdeki müşteriler, yinelenmeden ve en son yazılan başta. */
    List<Customer> findCustomers(Specification<LedgerEntry> specification, int limit);

    record Customer(String name, String phone) {
    }

    record TypeSum(LedgerEntryType type, LedgerPaymentMethod method, BigDecimal amount, BigDecimal commission) {
    }

    record CategorySum(Long categoryId, String name, BigDecimal amount) {
    }
}
