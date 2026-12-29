package com.warehouse.service;

import com.warehouse.dto.admin.ManualOrderRequest;
import com.warehouse.dto.store.PlaceOrderRequest;
import com.warehouse.entity.BundleItem;
import com.warehouse.entity.Cart;
import com.warehouse.entity.CartItem;
import com.warehouse.entity.Category;
import com.warehouse.entity.Customer;
import com.warehouse.entity.CustomerAddress;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.OrderStockAllocation;
import com.warehouse.entity.Product;
import com.warehouse.entity.ProductType;
import com.warehouse.entity.Stock;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.AddressType;
import com.warehouse.enums.CustomerStatus;
import com.warehouse.enums.DeliveryMethod;
import com.warehouse.enums.ManualPaymentState;
import com.warehouse.enums.OrderChannel;
import com.warehouse.enums.OrderStatus;
import com.warehouse.repository.CartItemRepository;
import com.warehouse.repository.CartRepository;
import com.warehouse.repository.CategoryRepository;
import com.warehouse.repository.CustomerAddressRepository;
import com.warehouse.repository.CustomerRepository;
import com.warehouse.repository.OrderItemRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.WarehouseRepository;
import jakarta.persistence.EntityManager;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Sipariş, hangi stok satırından kaç adet ayırdığını eksiksiz bilmeli.
 *
 * <p>Sipariş kalemi tek stok satırı tutuyordu. İki depodan ayrılan siparişte teslim ve iptal
 * yalnızca sonuncusuna işliyor, setlerin üyelerine ise hiç işlemiyordu; öbür satırların
 * rezervesi sahipsiz kalıyordu.</p>
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@ActiveProfiles("test")
@Transactional
class OrderAllocationServiceTest {

    @Autowired private OrderAllocationService allocationService;
    @Autowired private OrderStockAllocationRepository allocationRepository;
    @Autowired private CheckoutService checkoutService;
    @Autowired private ManualOrderService manualOrderService;
    @Autowired private StockRepository stockRepository;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private CustomerAddressRepository addressRepository;
    @Autowired private CartRepository cartRepository;
    @Autowired private CartItemRepository cartItemRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderItemRepository orderItemRepository;
    @Autowired private EntityManager entityManager;

    private Category category;
    private Warehouse warehouseA;
    private Warehouse warehouseB;
    private Customer customer;

    @BeforeEach
    void setUp() {
        category = new Category();
        category.setName("Pay Kategorisi");
        category.setSlug("pay-" + System.nanoTime());
        category = categoryRepository.save(category);
        warehouseA = warehouse("Depo A");
        warehouseB = warehouse("Depo B");
        customer = customer();
    }

    @Test
    @DisplayName("İki depodan ayrılan site siparişi iki payı da saklar")
    void siteOrderSplitAcrossTwoWarehousesRecordsBothShares() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);

        Order order = placeSiteOrder(line(fridge, 5));

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getProductId, OrderStockAllocation::getStockId,
                        OrderStockAllocation::getWarehouseId, OrderStockAllocation::getQuantity,
                        OrderStockAllocation::isLegacy)
                .containsExactly(
                        tuple(fridge.getId(), inA.getId(), warehouseA.getId(), 3, false),
                        tuple(fridge.getId(), inB.getId(), warehouseB.getId(), 2, false));
    }

    @Test
    @DisplayName("Birden çok kalemde her pay kendi kalemine yazılır")
    void eachShareBelongsToItsOwnOrderLine() {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        stock(fridge, warehouseA, 5);
        stock(oven, warehouseA, 5);

        Order order = placeSiteOrder(line(fridge, 1), line(oven, 2));

        assertThat(allocationRepository.findByOrderId(order.getId()))
                .extracting(share -> share.getOrderItem().getProduct().getId(),
                        OrderStockAllocation::getProductId, OrderStockAllocation::getQuantity)
                .containsExactlyInAnyOrder(
                        tuple(fridge.getId(), fridge.getId(), 1),
                        tuple(oven.getId(), oven.getId(), 2));
    }

    @Test
    @DisplayName("Set siparişi her üyenin payını ayrı saklar")
    void bundleOrderRecordsEachMember() {
        Product fridge = product("Buzdolabı");
        Product oven = product("Fırın");
        Stock fridgeStock = stock(fridge, warehouseA, 10);
        Stock ovenStock = stock(oven, warehouseB, 10);
        Product set = bundle(Map.of(fridge, 1, oven, 2));

        Order order = placeSiteOrder(line(set, 2));

        // Pay kayıtları yazılmış olmalı; snapshot'tan sonradan üretilmesi bu testi geçirmesin.
        assertThat(allocationRepository.findByOrderId(order.getId()))
                .extracting(OrderStockAllocation::getProductId, OrderStockAllocation::getStockId,
                        OrderStockAllocation::getWarehouseId, OrderStockAllocation::getQuantity)
                .containsExactlyInAnyOrder(
                        tuple(fridge.getId(), fridgeStock.getId(), warehouseA.getId(), 2),
                        tuple(oven.getId(), ovenStock.getId(), warehouseB.getId(), 4));
    }

    @Test
    @DisplayName("Elle girilen sipariş paylarını saklar")
    void manualOrderRecordsItsShares() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);

        Order order = manualOrderService.create(manualRequest(fridge, 5), "admin");
        flushAndClear();

        assertThat(allocationRepository.findByOrderId(order.getId()))
                .extracting(OrderStockAllocation::getProductId, OrderStockAllocation::getStockId,
                        OrderStockAllocation::getWarehouseId, OrderStockAllocation::getQuantity,
                        OrderStockAllocation::isLegacy)
                .containsExactly(
                        tuple(fridge.getId(), inA.getId(), warehouseA.getId(), 3, false),
                        tuple(fridge.getId(), inB.getId(), warehouseB.getId(), 2, false));
    }

    @Test
    @DisplayName("Payı olmayan eski elle sipariş snapshot'taki dağılımdan okunur")
    void oldOrderWithSnapshotSharesIsReadFromTheSnapshot() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);
        Order order = oldOrder(OrderStatus.PREPARING, fridge, 5, inA, Map.of("allocations", List.of(
                Map.of("stockId", inA.getId(), "warehouseId", warehouseA.getId(), "quantity", 3),
                Map.of("stockId", inB.getId(), "warehouseId", warehouseB.getId(), "quantity", 2))));

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getProductId, OrderStockAllocation::getStockId,
                        OrderStockAllocation::getQuantity, OrderStockAllocation::isLegacy)
                .containsExactly(
                        tuple(fridge.getId(), inA.getId(), 3, false),
                        tuple(fridge.getId(), inB.getId(), 2, false));
    }

    @Test
    @DisplayName("Eski set siparişi üyelerini snapshot'tan okur")
    void oldBundleOrderIsReadFromItsReservedMembers() {
        Product fridge = product("Buzdolabı");
        Stock fridgeStock = stock(fridge, warehouseA, 10);
        Product set = bundle(Map.of(fridge, 1));
        Order order = oldOrder(OrderStatus.PAID, set, 2, null, Map.of("isBundle", true,
                "reservedMembers", List.of(Map.of("productId", fridge.getId(), "stockId", fridgeStock.getId(),
                        "warehouseId", warehouseA.getId(), "quantity", 2))));

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getProductId, OrderStockAllocation::getStockId,
                        OrderStockAllocation::getQuantity, OrderStockAllocation::isLegacy)
                .containsExactly(tuple(fridge.getId(), fridgeStock.getId(), 2, false));
    }

    @Test
    @DisplayName("Dağılımı bilinmeyen eski sipariş tek stok satırıyla sürer")
    void oldOrderWithoutSharesFallsBackToItsSingleRow() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5);
        Order order = oldOrder(OrderStatus.PAID, fridge, 4, inA, Map.of());

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getProductId, OrderStockAllocation::getStockId,
                        OrderStockAllocation::getWarehouseId, OrderStockAllocation::getQuantity,
                        OrderStockAllocation::isLegacy)
                .containsExactly(tuple(fridge.getId(), inA.getId(), warehouseA.getId(), 4, true));
    }

    @Test
    @DisplayName("Eski sipariş ikinci okumada yeni pay üretmez")
    void readingAnOldOrderTwiceDoesNotDuplicateShares() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5);
        Order order = oldOrder(OrderStatus.SHIPPED, fridge, 4, inA, Map.of());

        List<Long> first = ids(allocationService.openAllocations(order));
        flushAndClear();
        List<Long> second = ids(allocationService.openAllocations(order));

        assertThat(first).hasSize(1);
        assertThat(second).isEqualTo(first);
        assertThat(allocationRepository.findByOrderId(order.getId())).hasSize(1);
    }

    @Test
    @DisplayName("Teslim edilmiş eski sipariş pay üretmez")
    void aDeliveredOldOrderProducesNoShares() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5);
        Order order = oldOrder(OrderStatus.DELIVERED, fridge, 4, inA, Map.of());

        assertThat(allocationService.openAllocations(order)).isEmpty();
        assertThat(allocationRepository.findByOrderId(order.getId())).isEmpty();
    }

    @Test
    @DisplayName("Tamamı çıkan ya da serbest kalan pay açık sayılmaz")
    void aFullyUsedShareIsNoLongerOpen() {
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, 3);
        Stock inB = stock(fridge, warehouseB, 2);
        Order order = placeSiteOrder(line(fridge, 5));
        OrderStockAllocation fromA = allocationRepository.findByOrderId(order.getId()).get(0);
        fromA.setShippedQuantity(2);
        fromA.setReleasedQuantity(1);
        flushAndClear();

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getStockId, OrderStockAllocation::remaining)
                .containsExactly(tuple(inB.getId(), 2));
    }

    @Test
    @DisplayName("Bozuk snapshot satırı siparişi patlatmaz, okunabilen paylar kalır")
    void malformedSnapshotEntriesAreSkipped() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5);
        List<Object> entries = Arrays.asList(
                Map.of("stockId", inA.getId().toString(), "warehouseId", warehouseA.getId().toString(), "quantity", "3"),
                Map.of("stockId", "yok", "warehouseId", warehouseA.getId(), "quantity", 1),
                Map.of("stockId", inA.getId(), "warehouseId", warehouseA.getId(), "quantity", -1),
                Map.of("warehouseId", warehouseA.getId(), "quantity", 1),
                "metin",
                null);
        Order order = oldOrder(OrderStatus.PAID, fridge, 5, inA, Map.of("allocations", entries));

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getStockId, OrderStockAllocation::getWarehouseId,
                        OrderStockAllocation::getQuantity)
                .containsExactly(tuple(inA.getId(), warehouseA.getId(), 3));
    }

    @Test
    @DisplayName("Snapshot'ın hiçbir satırı okunamıyorsa tek stok satırına dönülür")
    void anUnreadableSnapshotFallsBackToTheSingleRow() {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5);
        Order order = oldOrder(OrderStatus.PAID, fridge, 2, inA, Map.of("allocations", List.of("bozuk")));

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getStockId, OrderStockAllocation::getQuantity,
                        OrderStockAllocation::isLegacy)
                .containsExactly(tuple(inA.getId(), 2, true));
    }

    @Test
    @DisplayName("Deposu yazılmamış eski kalemin deposu stok satırından bulunur")
    void aMissingWarehouseIsTakenFromTheStockRow() {
        Product fridge = product("Buzdolabı");
        Stock inB = stock(fridge, warehouseB, 5);
        Order order = oldOrder(OrderStatus.PAID, fridge, 2, inB, Map.of());
        orderItemRepository.findByOrderId(order.getId()).get(0).setWarehouseId(null);
        flushAndClear();

        assertThat(allocationService.openAllocations(order))
                .extracting(OrderStockAllocation::getStockId, OrderStockAllocation::getWarehouseId)
                .containsExactly(tuple(inB.getId(), warehouseB.getId()));
    }

    @Test
    @DisplayName("Çıkan ve serbest kalan adet, ayrılan adedi aşarsa kayıt reddedilir")
    void aShareCannotBeUsedBeyondItsQuantity() {
        Product fridge = product("Buzdolabı");
        stock(fridge, warehouseA, 3);
        Order order = placeSiteOrder(line(fridge, 3));
        OrderStockAllocation share = allocationRepository.findByOrderId(order.getId()).get(0);
        share.setShippedQuantity(2);
        share.setReleasedQuantity(2);

        assertThatThrownBy(() -> entityManager.flush())
                .isInstanceOf(ConstraintViolationException.class)
                .hasMessageContaining("ayrılan adedi aşamaz");
    }

    @Test
    @DisplayName("Eksik okunan snapshot, kalem numarası ve bilinmeyen adetle log'lanır")
    void aPartlyReadableSnapshotIsReported(CapturedOutput output) {
        Product fridge = product("Buzdolabı");
        Stock inA = stock(fridge, warehouseA, 5);
        Order order = oldOrder(OrderStatus.PAID, fridge, 5, inA, Map.of("allocations", List.of(
                Map.of("stockId", inA.getId(), "warehouseId", warehouseA.getId(), "quantity", 3), "bozuk")));
        Long itemId = orderItemRepository.findByOrderId(order.getId()).get(0).getId();

        allocationService.openAllocations(order);

        assertThat(output).contains("Sipariş kalemi " + itemId + " snapshot'ı eksik okundu: 2 adedin");
    }

    @Test
    @DisplayName("Stok satırı bulunamayan kalem log'lanır")
    void anItemWithoutAnyStockRowIsReported(CapturedOutput output) {
        Product fridge = product("Buzdolabı");
        Order order = oldOrder(OrderStatus.PAID, fridge, 2, null, Map.of());
        Long itemId = orderItemRepository.findByOrderId(order.getId()).get(0).getId();

        assertThat(allocationService.openAllocations(order)).isEmpty();

        assertThat(output).contains("Sipariş kalemi " + itemId + " için stok satırı bulunamadı");
    }

    // ─── Kurulum ─────────────────────────────────────────────────────────────

    private record Line(Product product, int quantity) {}

    private static Line line(Product product, int quantity) {
        return new Line(product, quantity);
    }

    private Order placeSiteOrder(Line... lines) {
        Cart cart = new Cart();
        cart.setCustomer(customer);
        cart = cartRepository.save(cart);
        for (Line line : lines) {
            CartItem item = new CartItem();
            item.setCart(cart);
            item.setProduct(line.product());
            item.setQuantity(line.quantity());
            cartItemRepository.save(item);
        }

        CustomerAddress address = new CustomerAddress();
        address.setCustomer(customer);
        address.setTitle("Ev");
        address.setAddressType(AddressType.SHIPPING);
        address.setFirstName("Ayşe");
        address.setLastName("Yılmaz");
        address.setPhone("+905001234567");
        address.setCity("Niğde");
        address.setDistrict("Merkez");
        address.setAddressLine("Kale Mah.");
        address = addressRepository.save(address);
        flushAndClear();

        PlaceOrderRequest request = new PlaceOrderRequest();
        request.setShippingAddressId(address.getId());
        request.setPaymentMethod("CREDIT_CARD");
        request.setDistanceSalesContractAccepted(true);
        request.setPreliminaryInfoAccepted(true);
        Long orderId = checkoutService.placeOrder(customer.getId(), request, "127.0.0.1", "test").getOrderId();
        flushAndClear();
        return orderRepository.findById(orderId).orElseThrow();
    }

    private ManualOrderRequest manualRequest(Product product, int quantity) {
        ManualOrderRequest.Item item = new ManualOrderRequest.Item();
        item.setProductId(product.getId());
        item.setQuantity(quantity);

        ManualOrderRequest request = new ManualOrderRequest();
        request.setCustomerId(customer.getId());
        request.setFirstName("Ayşe");
        request.setLastName("Yılmaz");
        request.setPhone("+905001234567");
        request.setChannel(OrderChannel.PHONE);
        request.setPaymentMethod("DOOR_CASH");
        request.setPaymentState(ManualPaymentState.WAITING);
        request.setDeliveryMethod(DeliveryMethod.OWN_TRANSFER);
        request.setShippingAddress(Map.of("city", "Niğde", "addressLine", "Kale Mah."));
        request.setItems(List.of(item));
        return request;
    }

    /** Pay kaydı tutulmadan önce açılmış sipariş: yalnızca kalem ve snapshot var. */
    private Order oldOrder(OrderStatus status, Product product, int quantity, Stock stock,
                           Map<String, Object> snapshot) {
        BigDecimal total = product.getPrice().multiply(BigDecimal.valueOf(quantity));
        Order order = new Order();
        order.setOrderNumber("ORDESKI" + System.nanoTime() % 1_000_000_000);
        order.setCustomer(customer);
        order.setStatus(status);
        order.setSubtotal(total);
        order.setShippingCost(BigDecimal.ZERO);
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setVatTotal(BigDecimal.ZERO);
        order.setSctTotal(BigDecimal.ZERO);
        order.setGrandTotal(total);
        order.setPaymentMethod("CREDIT_CARD");
        order.setInstallmentCount(1);
        order.setDistanceSalesContractAccepted(true);
        order.setShippingAddressSnapshot(Map.of("city", "Niğde"));
        order.setBillingAddressSnapshot(Map.of("city", "Niğde"));
        order.setIpAddress("127.0.0.1");
        order = orderRepository.save(order);

        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setQuantity(quantity);
        item.setUnitPrice(product.getPrice());
        item.setVatRate(BigDecimal.ZERO);
        item.setLineTotal(total);
        item.setProductSnapshot(snapshot);
        if (stock != null) {
            item.setStockId(stock.getId());
            item.setWarehouseId(stock.getWarehouse().getId());
        }
        orderItemRepository.save(item);
        flushAndClear();
        return orderRepository.findById(order.getId()).orElseThrow();
    }

    /** Snapshot sayılarının veritabanından döndüğü tipleriyle okunması için. */
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static List<Long> ids(List<OrderStockAllocation> shares) {
        return shares.stream().map(OrderStockAllocation::getId).toList();
    }

    private Product product(String name) {
        return productRepository.save(newProduct(name));
    }

    private Product newProduct(String name) {
        Product product = new Product();
        product.setName(name);
        product.setSku("PAY-" + System.nanoTime());
        product.setSlug("pay-" + System.nanoTime());
        product.setCategory(category);
        product.setPrice(new BigDecimal("1000.00"));
        product.setVatRate(new BigDecimal("20.00"));
        product.setActive(true);
        product.setEcommerceVisible(true);
        return product;
    }

    private Product bundle(Map<Product, Integer> members) {
        Product set = newProduct("Beyaz Eşya Seti");
        set.setProductType(ProductType.BUNDLE);
        List<BundleItem> items = new ArrayList<>();
        members.forEach((member, quantity) -> {
            BundleItem item = new BundleItem();
            item.setBundle(set);
            item.setProduct(member);
            item.setQuantity(quantity);
            items.add(item);
        });
        set.setBundleItems(items);
        return productRepository.save(set);
    }

    private Warehouse warehouse(String name) {
        Warehouse warehouse = new Warehouse();
        warehouse.setName(name + " " + System.nanoTime());
        warehouse.setLocation("Niğde");
        return warehouseRepository.save(warehouse);
    }

    private Stock stock(Product product, Warehouse warehouse, int quantity) {
        Stock stock = new Stock();
        stock.setProduct(product);
        stock.setWarehouse(warehouse);
        stock.setQuantity(quantity);
        stock.setReservedQuantity(0);
        return stockRepository.save(stock);
    }

    private Customer customer() {
        Customer created = new Customer();
        created.setEmail("pay" + System.nanoTime() + "@test.com");
        created.setPasswordHash("$2a$10$hashedpassword");
        created.setFirstName("Ayşe");
        created.setLastName("Yılmaz");
        created.setPhone("+905001234567");
        created.setActive(true);
        created.setEmailVerified(true);
        created.setKvkkConsent(true);
        created.setKvkkConsentAt(LocalDateTime.now());
        created.setStatus(CustomerStatus.ACTIVE);
        created.setFailedLoginCount(0);
        return customerRepository.save(created);
    }
}
