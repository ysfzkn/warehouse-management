package com.warehouse.repository.ledger;

import com.warehouse.entity.ledger.ExpenseCategory;
import com.warehouse.entity.ledger.LedgerEntry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.util.List;

/** Adı Spring Data'nın aradığı biçimdedir: arayüz adı ve "Impl". */
class LedgerEntryAggregatesImpl implements LedgerEntryAggregates {

    private final EntityManager entityManager;

    LedgerEntryAggregatesImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public List<TypeSum> sumByTypeAndMethod(Specification<LedgerEntry> specification) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<TypeSum> query = cb.createQuery(TypeSum.class);
        Root<LedgerEntry> entry = query.from(LedgerEntry.class);
        query.select(cb.construct(TypeSum.class, entry.get("type"), entry.get("method"),
                        cb.sum(entry.<BigDecimal>get("amount")), cb.sum(entry.<BigDecimal>get("commission"))))
                .where(specification.toPredicate(entry, query, cb))
                .groupBy(entry.get("type"), entry.get("method"));
        return entityManager.createQuery(query).getResultList();
    }

    @Override
    public List<CategorySum> sumByCategory(Specification<LedgerEntry> specification) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<CategorySum> query = cb.createQuery(CategorySum.class);
        Root<LedgerEntry> entry = query.from(LedgerEntry.class);
        Join<LedgerEntry, ExpenseCategory> category = entry.join("category");
        query.select(cb.construct(CategorySum.class, category.get("id"), category.get("name"),
                        cb.sum(entry.<BigDecimal>get("amount"))))
                .where(specification.toPredicate(entry, query, cb))
                .groupBy(category.get("id"), category.get("name"));
        return entityManager.createQuery(query).getResultList();
    }

    @Override
    public List<String> findCreators(Specification<LedgerEntry> specification) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<String> query = cb.createQuery(String.class);
        Root<LedgerEntry> entry = query.from(LedgerEntry.class);
        Path<String> createdBy = entry.get("createdBy");
        query.select(createdBy).distinct(true)
                .where(specification.toPredicate(entry, query, cb))
                .orderBy(cb.asc(createdBy));
        return entityManager.createQuery(query).getResultList();
    }

    @Override
    public BigDecimal sumAmount(Specification<LedgerEntry> specification) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<BigDecimal> query = cb.createQuery(BigDecimal.class);
        Root<LedgerEntry> entry = query.from(LedgerEntry.class);
        query.select(cb.sum(entry.<BigDecimal>get("amount"))).where(specification.toPredicate(entry, query, cb));
        BigDecimal sum = entityManager.createQuery(query).getSingleResult();
        return sum == null ? BigDecimal.ZERO : sum;
    }

    @Override
    public List<Customer> findCustomers(Specification<LedgerEntry> specification, int limit) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Customer> query = cb.createQuery(Customer.class);
        Root<LedgerEntry> entry = query.from(LedgerEntry.class);
        Path<String> name = entry.get("customerName");
        Path<String> phone = entry.get("customerPhone");
        query.select(cb.construct(Customer.class, name, phone))
                .where(specification.toPredicate(entry, query, cb))
                .groupBy(name, phone)
                .orderBy(cb.desc(cb.max(entry.<Long>get("id"))));
        return entityManager.createQuery(query).setMaxResults(limit).getResultList();
    }
}
