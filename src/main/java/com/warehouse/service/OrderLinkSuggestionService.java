package com.warehouse.service;

import com.warehouse.constants.BusinessMessages;
import com.warehouse.dto.OrderLinkSuggestionDto;
import com.warehouse.dto.OrderLinkSuggestionRequest;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Product;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.OrderStatus;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.WarehouseRepository;
import com.warehouse.service.OrderAllocationService.LinkableUnits;
import com.warehouse.util.TurkishText;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Makbuz formuna, seçilen malı ayırmış siparişleri önerir.
 *
 * <p>Kalan adet, sunucunun bağlarken kullandığı kurala göre hesaplanır; başka sevkiyata söz
 * verilmiş adet önerilmez.</p>
 *
 * <p>Bilerek tek bir işlemde koşmaz: teslim edilmiş eski siparişlerin payı parça parça yazılır ve
 * her parçanın kilidi hemen bırakılır.</p>
 */
@Service
public class OrderLinkSuggestionService {

    /** Açık ve teslim edilmiş siparişlere ayrı ayrı uygulanır; ortak sınırda biri öbürünü gizlerdi. */
    private static final int MAX_SUGGESTIONS = 20;

    /** Malını hâlâ bekleyen siparişler. Ödemesi beklenen de görünür ama bağlanamaz. */
    private static final Set<OrderStatus> OPEN = EnumSet.of(
        OrderStatus.PENDING_PAYMENT, OrderStatus.PAID, OrderStatus.PREPARING, OrderStatus.SHIPPED);

    /**
     * Ayrılmış malı duruyorsa teslim edilmiş sipariş de mal bekliyordur: teslim edilemeyip dönen
     * mal siparişe yeniden ayrılır ama durumu değişmez.
     */
    private static final Set<OrderStatus> MAY_AWAIT_GOODS = EnumSet.of(OrderStatus.PENDING_PAYMENT,
        OrderStatus.PAID, OrderStatus.PREPARING, OrderStatus.SHIPPED, OrderStatus.DELIVERED);

    private static final Comparator<Candidate> OLDEST_FIRST =
        Comparator.comparing(Candidate::createdAt).thenComparing(Candidate::orderId);

    private static final Comparator<Candidate> MATCHING_FIRST =
        Comparator.comparing(Candidate::phoneMatches).reversed();

    private static final Comparator<Candidate> MATCHING_THEN_OLDEST = MATCHING_FIRST.thenComparing(OLDEST_FIRST);

    /** Elle yazılmış fiş çoğunlukla yakında teslim edilmiş siparişe aittir. */
    private static final Comparator<Candidate> MATCHING_THEN_NEWEST =
        MATCHING_FIRST.thenComparing(OLDEST_FIRST.reversed());

    private final OrderAllocationService orderAllocations;
    private final OrderRepository orders;
    private final ProductRepository products;
    private final WarehouseRepository warehouses;

    public OrderLinkSuggestionService(OrderAllocationService orderAllocations, OrderRepository orders,
                                      ProductRepository products, WarehouseRepository warehouses) {
        this.orderAllocations = orderAllocations;
        this.orders = orders;
        this.products = products;
        this.warehouses = warehouses;
    }

    /** @param reserved {@code units} içinden hâlâ ayrılmış duranlar; gerisi siparişin tesliminde düşmüştür */
    private record Candidate(Long orderId, boolean phoneMatches, LocalDateTime createdAt,
                             List<LinkableUnits> units, List<LinkableUnits> reserved) {

        private Candidate withUnits(List<LinkableUnits> found, List<LinkableUnits> stillReserved) {
            return new Candidate(orderId, phoneMatches, createdAt, found, stillReserved);
        }
    }

    /**
     * Önce telefonu eşleşenler, her grupta önce açık siparişler eskiden yeniye, sonra istenirse
     * teslim edilmişler yeniden eskiye. Her türden en çok {@value #MAX_SUGGESTIONS} tane döner.
     */
    public List<OrderLinkSuggestionDto> suggest(OrderLinkSuggestionRequest request) {
        String phone = request.getCustomerPhone();
        if (request.getOrderId() != null) {
            return toSuggestions(singleOrder(request.getOrderId(), phone, request.isIncludeDelivered()));
        }
        Set<Long> productIds = withoutNulls(request.getProductIds());
        // Teslim edilmişler ayrıca istendiyse açık payları da o listede sayılır; burada yinelenmez.
        List<Candidate> awaiting = request.isIncludeDelivered()
            ? openCandidates(orderAllocations.viewOpenSharesOfProducts(productIds), phone, OPEN)
            : awaitingGoods(productIds, phone);
        List<Candidate> found = new ArrayList<>(awaiting.stream()
            .sorted(MATCHING_THEN_OLDEST).limit(MAX_SUGGESTIONS).toList());
        if (request.isIncludeDelivered()) found.addAll(deliveredCandidates(productIds, phone));
        // Sıralama kararlıdır: aynı grupta açık siparişler önde, iki listenin kendi sırası korunur.
        return toSuggestions(found.stream().sorted(MATCHING_FIRST).toList());
    }

    /**
     * Bu telefonun, seçilen ürünleri ayırmış ve hâlâ bekleyen siparişi var mı? Ödemesi beklenen ve
     * malı geri dönmüş teslim edilmiş sipariş de sayılır: formun gösterdiği ile sunucunun karar
     * istediği siparişler aynı olmalı.
     */
    public boolean hasPhoneMatch(Collection<Long> productIds, String phone) {
        return awaitingGoods(withoutNulls(productIds), phone).stream().anyMatch(Candidate::phoneMatches);
    }

    /**
     * {@link #hasPhoneMatch} gibi, malı teslimde düşmüş ama hiçbir makbuza yazılmamış siparişler için.
     * Yalnızca elle fişte sorulur; form da teslim edilmiş siparişleri yalnızca orada gösterir.
     */
    public boolean hasDeliveredPhoneMatch(Collection<Long> productIds, String phone) {
        Set<Long> wanted = withoutNulls(productIds);
        if (wanted.isEmpty()) return false;
        List<Long> matching = orders.findDeliveredWithProducts(wanted).stream()
            .filter(order -> matches(phone, order.getCustomerPhone(), order.getShippingAddress()))
            .map(OrderRepository.DeliveredOrder::getId).toList();
        return orderAllocations.hasDeliveredUnits(matching, wanted);
    }

    private List<Candidate> awaitingGoods(Set<Long> productIds, String phone) {
        orderAllocations.recordPastSharesOfProducts(productIds);
        return openCandidates(orderAllocations.viewOpenSharesOfProducts(productIds), phone, MAY_AWAIT_GOODS);
    }

    private List<Candidate> singleOrder(Long orderId, String phone, boolean includeDelivered) {
        boolean delivered = orders.findStatusById(orderId).filter(OrderStatus.DELIVERED::equals).isPresent();
        if (!delivered || !includeDelivered) {
            if (delivered) orderAllocations.recordPastShares(List.of(orderId));
            return openCandidates(orderAllocations.viewOpenSharesOfOrder(orderId), phone, MAY_AWAIT_GOODS);
        }
        return orders.findAllWithCustomerByIds(List.of(orderId)).stream()
            .filter(order -> order.getStatus() == OrderStatus.DELIVERED)
            .map(order -> candidate(order, phone, orderAllocations.deliveredUnits(List.of(orderId)),
                orderAllocations.claimableUnits(orderAllocations.viewOpenSharesOfOrder(orderId))))
            .filter(candidate -> !candidate.units().isEmpty()).toList();
    }

    private List<Candidate> openCandidates(List<OrderStockAllocation> shares, String phone,
                                           Set<OrderStatus> statuses) {
        List<OrderStockAllocation> open = shares.stream()
            .filter(share -> statuses.contains(orderOf(share).getStatus())).toList();
        Map<Long, Order> byId = open.stream().map(OrderLinkSuggestionService::orderOf)
            .collect(Collectors.toMap(Order::getId, Function.identity(), (first, same) -> first));
        return byOrder(orderAllocations.claimableUnits(open)).entrySet().stream()
            .map(entry -> candidate(byId.get(entry.getKey()), phone, entry.getValue(), entry.getValue())).toList();
    }

    /**
     * Adetler sıraya göre parça parça okunur: teslim edilmiş siparişler birikir, çoğunun makbuzu
     * da çoktan kesilmiştir.
     */
    private List<Candidate> deliveredCandidates(Set<Long> productIds, String phone) {
        if (productIds.isEmpty()) return List.of();
        List<Candidate> ranked = orders.findDeliveredWithProducts(productIds).stream()
            .map(order -> new Candidate(order.getId(),
                matches(phone, order.getCustomerPhone(), order.getShippingAddress()),
                order.getCreatedAt(), List.of(), List.of()))
            .sorted(MATCHING_THEN_NEWEST).toList();
        List<Candidate> found = new ArrayList<>();
        for (int from = 0; from < ranked.size() && found.size() < MAX_SUGGESTIONS; from += MAX_SUGGESTIONS) {
            List<Candidate> chunk = ranked.subList(from, Math.min(ranked.size(), from + MAX_SUGGESTIONS));
            Map<Long, List<LinkableUnits>> units = byOrder(orderAllocations.deliveredUnits(
                    chunk.stream().map(Candidate::orderId).toList()).stream()
                .filter(line -> productIds.contains(line.productId())).toList());
            chunk.stream().filter(candidate -> units.containsKey(candidate.orderId()))
                .map(candidate -> candidate.withUnits(units.get(candidate.orderId()), List.of())).forEach(found::add);
        }
        if (found.isEmpty()) return found;
        // Adetlerden sonra okunur: pay kaydı olmayan eski siparişin payı yukarıda yazılır.
        Map<Long, List<LinkableUnits>> reserved = byOrder(
            orderAllocations.claimableUnits(orderAllocations.viewOpenSharesOfProducts(productIds)));
        return found.stream().limit(MAX_SUGGESTIONS).map(candidate -> candidate.withUnits(
            candidate.units(), reserved.getOrDefault(candidate.orderId(), List.of()))).toList();
    }

    private List<OrderLinkSuggestionDto> toSuggestions(List<Candidate> candidates) {
        if (candidates.isEmpty()) return List.of();
        List<LinkableUnits> units = candidates.stream().flatMap(candidate -> candidate.units().stream()).toList();
        Map<Long, Order> ordersById = orders.findAllWithCustomerByIds(
                candidates.stream().map(Candidate::orderId).toList()).stream()
            .collect(Collectors.toMap(Order::getId, Function.identity()));
        Map<Long, String> productNames = products.findAllById(
                units.stream().map(LinkableUnits::productId).distinct().toList()).stream()
            .collect(Collectors.toMap(Product::getId, Product::getName));
        Map<Long, String> warehouseNames = warehouses.findAllById(
                units.stream().map(LinkableUnits::warehouseId).distinct().toList()).stream()
            .collect(Collectors.toMap(Warehouse::getId, Warehouse::getName));
        return candidates.stream().filter(candidate -> ordersById.containsKey(candidate.orderId()))
            .map(candidate -> toSuggestion(ordersById.get(candidate.orderId()), candidate,
                toLines(candidate, productNames, warehouseNames)))
            .toList();
    }

    /**
     * Teslimde düşmüş adet ürünün bütün depolarında birlikte sayılır, çünkü makbuz da onu depoya
     * bakmadan karşılar. Olduğundan fazla yazılsaydı form, stoktan düşecek mala "düşmüştü" derdi.
     */
    private static List<OrderLinkSuggestionDto.Line> toLines(Candidate candidate, Map<Long, String> productNames,
                                                             Map<Long, String> warehouseNames) {
        Map<Long, Integer> deductedLeft = new HashMap<>();
        candidate.units().forEach(line -> deductedLeft.merge(line.productId(), line.units(), Integer::sum));
        candidate.reserved().forEach(line -> deductedLeft.merge(line.productId(), -line.units(), Integer::sum));
        List<OrderLinkSuggestionDto.Line> lines = new ArrayList<>();
        for (LinkableUnits line : candidate.units()) {
            int reservedHere = candidate.reserved().stream()
                .filter(other -> other.productId().equals(line.productId())
                    && other.warehouseId().equals(line.warehouseId()))
                .mapToInt(LinkableUnits::units).sum();
            int deducted = Math.max(0, Math.min(deductedLeft.get(line.productId()), line.units() - reservedHere));
            deductedLeft.merge(line.productId(), -deducted, Integer::sum);
            lines.add(new OrderLinkSuggestionDto.Line(line.productId(), productNames.get(line.productId()),
                line.units(), warehouseNames.get(line.warehouseId()), deducted));
        }
        return lines;
    }

    private static OrderLinkSuggestionDto toSuggestion(Order order, Candidate candidate,
                                                       List<OrderLinkSuggestionDto.Line> lines) {
        boolean unpaid = order.getStatus() == OrderStatus.PENDING_PAYMENT;
        return new OrderLinkSuggestionDto(order.getId(), order.getOrderNumber(),
            order.getCustomer().getFirstName() + " " + order.getCustomer().getLastName(), order.getStatus(),
            candidate.phoneMatches(), !unpaid, unpaid ? BusinessMessages.CONFIRM_PAYMENT_FIRST : null, lines);
    }

    private static Candidate candidate(Order order, String phone, List<LinkableUnits> units,
                                       List<LinkableUnits> reserved) {
        return new Candidate(order.getId(),
            matches(phone, order.getCustomer().getPhone(), order.getShippingAddressSnapshot()),
            order.getCreatedAt(), units, reserved);
    }

    /** Malı alan kişi hesabın sahibi olmayabilir; teslimat adresindeki telefon da sayılır. */
    private static boolean matches(String phone, String customerPhone, Map<String, Object> shippingAddress) {
        return TurkishText.phonesMatch(phone, customerPhone)
            || (shippingAddress != null && shippingAddress.get("phone") instanceof String shippingPhone
                && TurkishText.phonesMatch(phone, shippingPhone));
    }

    private static Map<Long, List<LinkableUnits>> byOrder(List<LinkableUnits> units) {
        return units.stream().collect(Collectors.groupingBy(
            LinkableUnits::orderId, LinkedHashMap::new, Collectors.toList()));
    }

    private static Order orderOf(OrderStockAllocation share) {
        return share.getOrderItem().getOrder();
    }

    private static Set<Long> withoutNulls(Collection<Long> ids) {
        return ids == null ? Set.of()
            : ids.stream().filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
    }
}
