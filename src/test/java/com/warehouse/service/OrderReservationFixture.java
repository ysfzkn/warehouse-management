package com.warehouse.service;

import com.warehouse.dto.ServiceHandoverRequest;
import com.warehouse.entity.Category;
import com.warehouse.entity.Customer;
import com.warehouse.entity.Order;
import com.warehouse.entity.OrderItem;
import com.warehouse.entity.Product;
import com.warehouse.entity.Stock;
import com.warehouse.entity.StockTransfer;
import com.warehouse.entity.Warehouse;
import com.warehouse.enums.CustomerStatus;
import com.warehouse.enums.OrderStatus;
import com.warehouse.repository.CategoryRepository;
import com.warehouse.repository.CustomerRepository;
import com.warehouse.repository.OrderItemRepository;
import com.warehouse.repository.OrderRepository;
import com.warehouse.repository.OrderStockAllocationRepository;
import com.warehouse.repository.ProductRepository;
import com.warehouse.repository.StockRepository;
import com.warehouse.repository.WarehouseRepository;
import com.warehouse.service.OrderAllocationService.AllocationLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Sipariş önerisi ve rezerve dökümü testlerinin ortak kurulumu.
 *
 * <p>Bilerek {@code @Transactional} değil: her adım üretimdeki gibi kendi işleminde koşar, bu
 * yüzden satırlar elle silinir.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
abstract class OrderReservationFixture {

    static final String PHONE = "+905559876543";
    static final String OTHER_PHONE = "+905001112233";

    @Autowired OrderAllocationService allocationService;
    @Autowired ServiceHandoverService handoverService;
    @Autowired StockTransferService transferService;
    @Autowired OrderStockAllocationRepository allocationRepository;
    @Autowired StockRepository stockRepository;
    @Autowired OrderItemRepository orderItemRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired private WarehouseRepository warehouseRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private CustomerRepository customerRepository;

    @MockBean AdminSecurityService adminSecurityService;
    @MockBean NotificationService notificationService;

    private Category category;
    Warehouse warehouseA;
    Warehouse warehouseB;
    Customer ayse;
    Customer mehmet;

    @BeforeEach
    void setUpRows() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "admin", "pw", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        category = new Category();
        category.setName("Sipariş Önerisi");
        category.setSlug("siparis-onerisi-" + System.nanoTime());
        category = categoryRepository.save(category);
        warehouseA = warehouse("Depo A");
        warehouseB = warehouse("Depo B");
        ayse = customer("Ayşe", "Yılmaz", PHONE);
        mehmet = customer("Mehmet", "Kaya", OTHER_PHONE);
    }

    @AfterEach
    void removeCommittedRows() {
        SecurityContextHolder.clearContext();
        String warehouses = "(" + warehouseA.getId() + "," + warehouseB.getId() + ")";
        String customers = "(" + ayse.getId() + "," + mehmet.getId() + ")";
        String transfers = "(SELECT id FROM stock_transfers WHERE source_warehouse_id IN " + warehouses + ")";
        String orders = "(SELECT id FROM orders WHERE customer_id IN " + customers + ")";
        String products = "(SELECT id FROM products WHERE category_id = " + category.getId() + ")";
        List.of("DELETE FROM delivery_receipt_revisions WHERE receipt_id IN "
                        + "(SELECT id FROM delivery_receipts WHERE stock_transfer_id IN " + transfers + ")",
                "DELETE FROM delivery_receipts WHERE stock_transfer_id IN " + transfers,
                "DELETE FROM transfer_return_items WHERE transfer_return_id IN "
                        + "(SELECT id FROM transfer_returns WHERE stock_transfer_id IN " + transfers + ")",
                "DELETE FROM transfer_returns WHERE stock_transfer_id IN " + transfers,
                "DELETE FROM stock_transfer_items WHERE stock_transfer_id IN " + transfers,
                "DELETE FROM stock_transfers WHERE source_warehouse_id IN " + warehouses,
                "DELETE FROM stock_events WHERE product_id IN " + products,
                "DELETE FROM order_status_history WHERE order_id IN " + orders,
                "DELETE FROM payment_transactions WHERE order_id IN " + orders,
                "DELETE FROM order_items WHERE order_id IN " + orders,
                "DELETE FROM orders WHERE customer_id IN " + customers,
                "DELETE FROM customers WHERE id IN " + customers,
                "DELETE FROM stocks WHERE product_id IN " + products,
                "DELETE FROM products WHERE category_id = " + category.getId(),
                "DELETE FROM warehouses WHERE id IN " + warehouses,
                "DELETE FROM categories WHERE id = " + category.getId()).forEach(jdbc::execute);
    }

    /** Siparişin bir kalemi ve bu kalemin ayırdığı paylar. */
    record OrderLine(Product product, int quantity, List<AllocationLine> shares) {}

    static OrderLine share(Stock stock, int quantity) {
        return new OrderLine(stock.getProduct(), quantity, List.of(allocation(stock, quantity)));
    }

    static AllocationLine allocation(Stock stock, int quantity) {
        return new AllocationLine(stock.getProduct().getId(), stock.getId(), stock.getWarehouse().getId(), quantity);
    }

    Order order(Customer customer, OrderStatus status, OrderLine... lines) {
        Order order = orderRepository.save(newOrder(customer, status));
        for (OrderLine line : lines) {
            AllocationLine first = line.shares().get(0);
            allocationService.record(item(order, line.product(), line.quantity(), first.stockId(),
                    first.warehouseId(), Map.of("name", line.product().getName())), line.shares());
        }
        return order;
    }

    /** Pay kaydı tutulmadan önce açılmış sipariş. */
    Order oldOrder(Customer customer, OrderStatus status, Stock stock, int quantity) {
        Order order = orderRepository.save(newOrder(customer, status));
        item(order, stock.getProduct(), quantity, stock.getId(), stock.getWarehouse().getId(),
                Map.of("name", stock.getProduct().getName()));
        return order;
    }

    OrderItem item(Order order, Product product, int quantity, Long stockId, Long warehouseId,
                   Map<String, Object> snapshot) {
        OrderItem item = new OrderItem();
        item.setOrder(order);
        item.setProduct(product);
        item.setQuantity(quantity);
        item.setUnitPrice(product.getPrice());
        item.setVatRate(BigDecimal.ZERO);
        item.setLineTotal(product.getPrice().multiply(BigDecimal.valueOf(quantity)));
        item.setProductSnapshot(snapshot);
        item.setStockId(stockId);
        item.setWarehouseId(warehouseId);
        return orderItemRepository.save(item);
    }

    Order newOrder(Customer customer, OrderStatus status) {
        Order order = new Order();
        order.setOrderNumber("ORDONR" + System.nanoTime() % 1_000_000_000_000L);
        order.setCustomer(customer);
        order.setStatus(status);
        order.setSubtotal(BigDecimal.TEN);
        order.setGrandTotal(BigDecimal.TEN);
        order.setPaymentMethod("CREDIT_CARD");
        order.setDistanceSalesContractAccepted(true);
        order.setShippingAddressSnapshot(Map.of("city", "Niğde"));
        order.setBillingAddressSnapshot(Map.of("city", "Niğde"));
        order.setIpAddress("127.0.0.1");
        return order;
    }

    /** Bugün çıkan makbuz; tarih verilirse ileri tarihli çıkış. */
    ServiceHandoverService.Result handOver(Order order, LocalDateTime scheduledAt, Warehouse from,
                                           Product product, int... quantities) {
        ServiceHandoverRequest request = new ServiceHandoverRequest();
        request.setSourceWarehouseId(from.getId());
        request.setCustomerFullName("Fatma Demir");
        request.setCustomerPhone("05001234567");
        request.setCustomerAddress("Kale Mah. Niğde");
        request.setOrderId(order == null ? null : order.getId());
        request.setScheduledDeliveryAt(scheduledAt);
        request.setItems(Arrays.stream(quantities).mapToObj(quantity -> {
            ServiceHandoverRequest.Item line = new ServiceHandoverRequest.Item();
            line.setProductId(product.getId());
            line.setQuantity(quantity);
            return line;
        }).toList());
        return handoverService.handOver(request, "admin");
    }

    ServiceHandoverService.Result plan(Order order, Warehouse from, Product product, int... quantities) {
        return handOver(order, LocalDateTime.now().plusDays(3), from, product, quantities);
    }

    void placedAt(Order order, LocalDateTime createdAt) {
        jdbc.update("UPDATE orders SET created_at = ? WHERE id = ?", createdAt, order.getId());
    }

    Product product(String name) {
        Product product = new Product();
        product.setName(name);
        product.setSku("ONR-" + System.nanoTime());
        product.setSlug("oneri-" + System.nanoTime());
        product.setCategory(category);
        product.setPrice(new BigDecimal("1000.00"));
        product.setVatRate(new BigDecimal("20.00"));
        product.setActive(true);
        return productRepository.save(product);
    }

    Stock stock(Product product, Warehouse warehouse, int quantity, int reserved) {
        Stock stock = new Stock();
        stock.setProduct(product);
        stock.setWarehouse(warehouse);
        stock.setQuantity(quantity);
        stock.setReservedQuantity(reserved);
        // Sürüm alanı dolu geldiği için kayıt birleştirilir; dönen satırın ürünü boş vekildir.
        Stock saved = stockRepository.save(stock);
        saved.setProduct(product);
        saved.setWarehouse(warehouse);
        return saved;
    }

    private Warehouse warehouse(String name) {
        Warehouse warehouse = new Warehouse();
        warehouse.setName(name + " " + System.nanoTime());
        warehouse.setLocation("Niğde");
        return warehouseRepository.save(warehouse);
    }

    private Customer customer(String firstName, String lastName, String phone) {
        Customer created = new Customer();
        created.setEmail("oneri" + System.nanoTime() + "@test.com");
        created.setPasswordHash("$2a$10$hashedpassword");
        created.setFirstName(firstName);
        created.setLastName(lastName);
        created.setPhone(phone);
        created.setStatus(CustomerStatus.ACTIVE);
        return customerRepository.save(created);
    }
}
