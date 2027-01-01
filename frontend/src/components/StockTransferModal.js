import React, { useState, useEffect, useCallback, useMemo, useRef } from 'react';
import axios from 'axios';
import useSecurityCodePrompt from './useSecurityCodePrompt';
import {
  extractPhoneDigits,
  isPhoneComplete,
  formatPhoneForSubmit,
  formatPhoneForDisplay,
  formatPhoneInputValue,
  PHONE_PLACEHOLDER,
} from '../utils/phone';
import { compressImage } from '../utils/image';
import CustomerLinkPicker from './CustomerLinkPicker';
import { useCustomerActivityCheck } from './CustomerActivityWarning';
import { DriverPicker, PastCustomerPicker, VehiclePicker } from './TransferPeoplePicker';
import { toTitleCaseTr } from '../utils/name';
import { availableAfterClaim, claimsInWarehouse } from '../utils/handover';

/**
 * Siparişin kalan ürünleri, sipariş kalemi biçiminde. Paylardan okunur: tamamı çıkan ürün
 * gelmez, setin üyeleri kendi ürünleriyle gelir.
 */
const remainingItems = (orderItems, lines) => {
  const byProduct = new Map();
  lines.forEach((line) => {
    const known = byProduct.get(line.productId);
    byProduct.set(line.productId, {
      productId: line.productId,
      productName: line.productName,
      stockId: orderItems.find((item) => item.productId === line.productId)?.stockId,
      quantity: (known?.quantity || 0) + line.remaining,
    });
  });
  return [...byProduct.values()];
};

const quantityOf = (items, productId) =>
  items
    .filter((item) => String(item.productId) === String(productId))
    .reduce((sum, item) => sum + (Number(item.quantity) || 0), 0);

/** Listedeki adedi siparişin kalanını tutmayan sipariş ürünleri. */
const remainderMismatches = (orderItems, lines, transferItems) => {
  const remaining = remainingItems(orderItems, lines);
  const names = new Map([...orderItems, ...remaining].map((item) => [item.productId, item.productName]));
  return [...names]
    .map(([productId, productName]) => ({
      productId,
      productName,
      listed: quantityOf(transferItems, productId),
      remaining: quantityOf(remaining, productId),
    }))
    .filter((item) => item.listed !== item.remaining);
};

const StockTransferModal = ({ stock, order, onSuccess, onClose, lockToCustomerDelivery = false }) => {
  const [currentStep, setCurrentStep] = useState(1);
  // An order-linked shipment is always a customer delivery.
  const lockCustomerDelivery = lockToCustomerDelivery || Boolean(order);
  const initialTransferType = lockCustomerDelivery ? 'CUSTOMER_DELIVERY' : 'WAREHOUSE';
  const role = (typeof window !== 'undefined' && localStorage.getItem('auth_role')) || 'ADMIN';
  const isAdmin = role === 'ADMIN';
  const { askCode: askSecurityCode } = useSecurityCodePrompt();
  const {
    confirm: confirmCustomerActivity,
    checking: activityChecking,
    dialog: activityDialog,
  } = useCustomerActivityCheck();

  // Get current date/time in Turkey timezone (GMT+3)
  const getTurkeyDateTime = () => {
    const now = new Date();
    // Convert to Turkey time (GMT+3)
    const turkeyTime = new Date(now.toLocaleString('en-US', { timeZone: 'Europe/Istanbul' }));
    // Format as datetime-local input value (YYYY-MM-DDTHH:mm)
    const year = turkeyTime.getFullYear();
    const month = String(turkeyTime.getMonth() + 1).padStart(2, '0');
    const day = String(turkeyTime.getDate()).padStart(2, '0');
    const hours = String(turkeyTime.getHours()).padStart(2, '0');
    const minutes = String(turkeyTime.getMinutes()).padStart(2, '0');
    return `${year}-${month}-${day}T${hours}:${minutes}`;
  };

  const [formData, setFormData] = useState({
    sourceWarehouseId: stock?.warehouse?.id || '',
    destinationWarehouseId: '',
    driverName: '',
    driverTcId: '',
    driverPhone: '',
    vehiclePlate: '',
    notes: '',
    transferDate: getTurkeyDateTime(),
    transferType: initialTransferType,
    customerFullName: '',
    customerPhone: '',
    customerAddress: '',
  });

  const [warehouses, setWarehouses] = useState([]);
  const [products, setProducts] = useState([]);
  const [warehouseStocks, setWarehouseStocks] = useState([]);
  const [stockLoading, setStockLoading] = useState(false);
  const [transferItems, setTransferItems] = useState([]);
  const [itemForm, setItemForm] = useState({ productId: '', stockId: '', quantity: '' });
  const [loading, setLoading] = useState(false);
  const [loadingData, setLoadingData] = useState(true);
  const [error, setError] = useState(null);
  const [validationErrors, setValidationErrors] = useState({});
  const [submitSuccess, setSubmitSuccess] = useState(null);
  const [createdTransferId, setCreatedTransferId] = useState(null);
  const [stockSearchTerm, setStockSearchTerm] = useState('');
  const INITIAL_VISIBLE_STOCKS = 12;
  const [visibleStockCount, setVisibleStockCount] = useState(INITIAL_VISIBLE_STOCKS);

  // Per-item photo state: keyed by stockId
  const [itemPhotos, setItemPhotos] = useState({});
  const [photoUploads, setPhotoUploads] = useState({});
  const [pendingItemPhotos, setPendingItemPhotos] = useState({});
  // Sipariş satırlarının kaynağı: `fallback` siparişteki tam adet (kalan okunamadı), `corrected`
  // sonradan okunan kalanla düzeltilmiş, `remaining` baştan kalan. `productIds` yalnızca fallback'te.
  const [orderSeed, setOrderSeed] = useState({ source: null, productIds: [] });
  // Recipient's e-commerce account, when they have one. Optional by design.
  const [linkedCustomer, setLinkedCustomer] = useState(null);
  // Set when a driver is picked from the directory; the plate list is narrowed to their vehicles.
  const [selectedDriverId, setSelectedDriverId] = useState(null);
  const requireAdminSecurityHeaders = async () => {
    if (!isAdmin) return {};
    const code = await askSecurityCode();
    if (code === null) {
      throw new Error('ADMIN_SECURITY_CANCELLED');
    }
    return { 'X-ADMIN-SECURITY-CODE': code };
  };
  const transferTypeOptions = [
    {
      key: 'WAREHOUSE',
      label: 'Depo Transferi',
      icon: 'fa-warehouse',
      accent: 'primary',
      hint: 'Şubeler arası stok taşıma',
    },
    {
      key: 'CUSTOMER_DELIVERY',
      label: 'Müşteri Sevkiyatı',
      icon: 'fa-shipping-fast',
      accent: 'info',
      hint: 'Depodan müşteriye sevk',
    },
  ];

  const getPhoneValidationClass = (value, error) => {
    if (error) return 'is-invalid';
    if (isPhoneComplete(value)) return 'is-valid';
    return '';
  };

  const showToast = (message, type = 'success') => {
    if (typeof document === 'undefined') return;
    const toast = document.createElement('div');
    const bgClass =
      type === 'success' ? 'text-bg-success' : type === 'warning' ? 'text-bg-warning' : 'text-bg-danger';
    const icon =
      type === 'success'
        ? 'fa-check-circle'
        : type === 'warning'
          ? 'fa-exclamation-triangle'
          : 'fa-times-circle';
    toast.className = `toast align-items-center ${bgClass} border-0 position-fixed top-0 end-0 m-3 show`;
    toast.setAttribute('role', 'alert');
    toast.style.zIndex = '9999';
    toast.innerHTML = `
      <div class="d-flex align-items-center">
        <div class="toast-body d-flex align-items-center">
          <i class="fas ${icon} me-2"></i>
          <span>${message}</span>
        </div>
        <button type="button" class="btn-close ${
          type === 'success' ? 'btn-close-white' : ''
        } me-2 m-auto" data-bs-dismiss="toast" aria-label="Kapat"></button>
      </div>
    `;
    document.body.appendChild(toast);
    const timeout = type === 'success' ? 4000 : 7000;
    setTimeout(() => {
      try {
        toast.classList.remove('show');
        setTimeout(() => {
          try {
            document.body.removeChild(toast);
          } catch {}
        }, 300);
      } catch {}
    }, timeout);
  };

  const handlePhoneInput = (field, rawValue) => {
    const digits = extractPhoneDigits(rawValue);
    setFormData((prev) => ({
      ...prev,
      [field]: digits,
    }));
    if (validationErrors[field]) {
      setValidationErrors((prev) => ({ ...prev, [field]: '' }));
    }
  };

  const loadItemPhotoMeta = useCallback(async (transferId) => {
    if (!transferId) return;
    try {
      const response = await axios.get(`/api/stock-transfers/${transferId}`);
      const transfer = response.data;
      if (!transfer || !Array.isArray(transfer.items)) return;

      const photoState = {};
      await Promise.all(
        transfer.items.map(async (item) => {
          try {
            const metaResp = await axios.get(`/api/stock-transfer-items/${item.id}/photo`);
            photoState[item.product.id] = {
              itemId: item.id,
              meta: metaResp.data,
              loading: false,
              error: null,
            };
          } catch {
            // no photo for this item – ignore
          }
        })
      );
      if (Object.keys(photoState).length > 0) {
        setItemPhotos(photoState);
      }
    } catch (e) {
      console.warn('Failed to load transfer item photos', e);
    }
  }, []);

  useEffect(() => {
    if (lockCustomerDelivery) {
      setFormData((prev) => {
        if (prev.transferType === 'CUSTOMER_DELIVERY') {
          return prev;
        }
        return {
          ...prev,
          transferType: 'CUSTOMER_DELIVERY',
        };
      });
      setCurrentStep(1);
    }
  }, [lockCustomerDelivery]);

  // Siparişin hâlâ ayrılmış duran malı. Siparişteki adet kullanılamaz: bir kısmı çıkmış olabilir.
  const [orderAllowance, setOrderAllowance] = useState({ status: 'loading', lines: [] });
  const orderId = order?.id;

  const fetchOrderAllowance = useCallback(async () => {
    if (!orderId) return;
    // Uyarı yanıt gelene dek durur: adetler o ana kadar siparişin kalanı değildir.
    setOrderAllowance((prev) => (prev.status === 'error' ? { ...prev, retrying: true } : prev));
    try {
      const response = await axios.post('/api/stock-transfers/order-suggestions', { orderId });
      const suggestion = Array.isArray(response.data) ? response.data[0] : null;
      setOrderAllowance({ status: 'ready', lines: suggestion?.lines || [] });
    } catch (err) {
      console.error('Error fetching order allowance:', err);
      setOrderAllowance((prev) => ({ status: 'error', lines: prev.lines }));
    }
  }, [orderId]);

  useEffect(() => {
    fetchOrderAllowance();
  }, [fetchOrderAllowance]);

  const allowanceLines = orderAllowance.lines;
  const calculateAvailableQuantity = useCallback(
    (stockRecord) => {
      if (!stockRecord) return 0;
      const claims = claimsInWarehouse({ lines: allowanceLines }, stockRecord.warehouse?.name);
      return Math.max(0, availableAfterClaim(stockRecord, [], claims));
    },
    [allowanceLines]
  );

  const syncItemsWithStocks = useCallback(
    (stocks) => {
      setTransferItems((prev) =>
        prev.map((item) => {
          const stockMatch =
            stocks.find((s) => String(s.id) === String(item.stockId)) ||
            stocks.find((s) => s.product?.id === item.productId);
          const available = calculateAvailableQuantity(stockMatch);
          return {
            ...item,
            availableQuantity: available,
            quantity: Math.min(item.quantity, available || item.quantity),
          };
        })
      );
    },
    [calculateAvailableQuantity]
  );

  // Geç gelen eski yanıt, siparişin payını bilmeden hesaplanmış adetle satırları düşürmesin.
  const latestStockRequest = useRef(0);

  const fetchWarehouseStocks = useCallback(
    async (warehouseId) => {
      const request = ++latestStockRequest.current;
      const isStale = () => request !== latestStockRequest.current;
      if (!warehouseId) {
        setWarehouseStocks([]);
        setTransferItems([]);
        return;
      }
      try {
        setStockLoading(true);
        const response = await axios.get(`/api/stocks/warehouse/${warehouseId}`);
        if (isStale()) return;
        const stocks = Array.isArray(response.data) ? response.data : [];
        setWarehouseStocks(stocks);
        syncItemsWithStocks(stocks);
      } catch (err) {
        if (isStale()) return;
        console.error('Error fetching warehouse stocks:', err);
        setWarehouseStocks([]);
        setTransferItems([]);
      } finally {
        if (!isStale()) setStockLoading(false);
      }
    },
    [syncItemsWithStocks]
  );

  useEffect(() => {
    console.log('StockTransferModal mounted, fetching data...');
    const fetchData = async () => {
      setLoadingData(true);
      await fetchWarehouses();
      if (!stock) {
        await fetchProducts();
      }
      setLoadingData(false);
    };
    fetchData();
  }, [stock]);

  useEffect(() => {
    if (stock?.product?.id && stock?.warehouse?.id) {
      setFormData((prev) => ({
        ...prev,
        sourceWarehouseId: stock.warehouse.id,
      }));
      setTransferItems([
        {
          stockId: stock.id ? String(stock.id) : undefined,
          productId: stock.product.id,
          productName: stock.product.name,
          sku: stock.product.sku,
          quantity: 1,
          availableQuantity: calculateAvailableQuantity(stock),
        },
      ]);
    }
  }, [stock, calculateAvailableQuantity]);

  // Order-linked shipment: pre-fill the recipient and start from the warehouse the order
  // was reserved in, so the operator only has to enter driver and vehicle details.
  useEffect(() => {
    if (!order) return;
    const warehouseId = (order.items || []).find((item) => item.warehouseId)?.warehouseId;
    setFormData((prev) => ({
      ...prev,
      transferType: 'CUSTOMER_DELIVERY',
      sourceWarehouseId: prev.sourceWarehouseId || warehouseId || '',
      customerFullName: prev.customerFullName || order.customerName || '',
      customerPhone: prev.customerPhone || formatPhoneInputValue(order.customerPhone || ''),
      customerAddress: prev.customerAddress || order.customerAddress || '',
      notes: prev.notes || `Sipariş ${order.orderNumber} sevkiyatı`,
    }));
    if (order.customer?.id) setLinkedCustomer(order.customer);
  }, [order]);

  /** Sipariş kalemlerini bu deponun stok satırlarına çevirir; depoda olmayan ürün atlanır. */
  const toTransferItems = (wanted, unconfirmed) =>
    wanted
      .map((orderItem) => {
        const match =
          warehouseStocks.find((s) => String(s.id) === String(orderItem.stockId)) ||
          warehouseStocks.find((s) => String(s.product?.id) === String(orderItem.productId));
        if (!match) return null;
        const available = calculateAvailableQuantity(match);
        return {
          stockId: String(match.id),
          productId: match.product?.id,
          productName: match.product?.name || orderItem.productName,
          sku: match.product?.sku || orderItem.productSku,
          quantity: Math.max(1, Math.min(Number(orderItem.quantity) || 1, available || 1)),
          availableQuantity: available,
          // Kalan okunamadan gelen adet; kullanıcı değiştirince onun kararı sayılır.
          unconfirmed,
        };
      })
      .filter(Boolean);

  const warnAboutSeed = (wanted, seeded) => {
    if (wanted.length === 0) {
      showToast('Bu siparişe ayrılmış mal kalmamış; gerekiyorsa ürünleri listeden elle ekleyin.', 'warning');
    } else if (seeded.length < wanted.length) {
      showToast('Siparişteki bazı ürünler bu depoda bulunamadı; listeden elle ekleyin.', 'warning');
    }
  };

  // The order's lines are seeded once the source warehouse's stock list has loaded.
  useEffect(() => {
    if (!order?.items?.length || orderSeed.source) return;
    if (!formData.sourceWarehouseId || !warehouseStocks.length) return;
    if (orderAllowance.status === 'loading') return;
    // Kalan okunamadıysa siparişteki adetle başlanır; kalan okununca aşağıda düzeltilir.
    const fallback = orderAllowance.status === 'error';
    const wanted = fallback ? order.items : remainingItems(order.items, orderAllowance.lines);
    const seeded = toTransferItems(wanted, fallback);
    setOrderSeed({
      source: fallback ? 'fallback' : 'remaining',
      productIds: fallback ? seeded.map((item) => item.productId) : [],
    });
    if (seeded.length) setTransferItems(seeded);
    warnAboutSeed(wanted, seeded);
  }, [order, orderSeed, orderAllowance, formData.sourceWarehouseId, warehouseStocks]); // eslint-disable-line react-hooks/exhaustive-deps

  // Kalan sonradan okunabildi: tam adetle gelmiş satırlar kalanla değişir. Kullanıcının
  // değiştirdiği, eklediği ya da çıkardığı ürüne dokunulmaz; farkı uyarıda yazar.
  useEffect(() => {
    if (orderSeed.source !== 'fallback' || orderAllowance.status !== 'ready') return;
    const untouched = transferItems.filter((item) => item.unconfirmed);
    const kept = transferItems.filter((item) => !item.unconfirmed);
    const removedByUser = orderSeed.productIds.filter(
      (productId) => !transferItems.some((item) => item.productId === productId)
    );
    const decided = new Set([...kept.map((item) => item.productId), ...removedByUser]);
    const remaining = remainingItems(order.items, orderAllowance.lines);
    const wanted = remaining.filter((item) => !decided.has(item.productId));
    const corrected = toTransferItems(wanted, false);
    untouched
      .filter((item) => !corrected.some((line) => line.stockId === item.stockId))
      .forEach((item) => handleRemoveItem(item.stockId)); // fotoğrafı da gider
    setTransferItems([...corrected, ...kept]);
    setOrderSeed({ source: 'corrected', productIds: [] });
    if (remaining.length === 0 || corrected.length < wanted.length) {
      warnAboutSeed(wanted, corrected);
    } else if (corrected.length) {
      showToast('Adetler siparişin kalanına göre güncellendi.');
    }
  }, [order, orderSeed, orderAllowance, transferItems]); // eslint-disable-line react-hooks/exhaustive-deps

  const mismatches =
    orderSeed.source === 'corrected'
      ? remainderMismatches(order.items, orderAllowance.lines, transferItems)
      : [];

  useEffect(() => {
    if (formData.sourceWarehouseId) {
      fetchWarehouseStocks(formData.sourceWarehouseId);
    } else {
      setWarehouseStocks([]);
      setTransferItems([]);
    }
  }, [formData.sourceWarehouseId, fetchWarehouseStocks]);

  useEffect(() => {
    setStockSearchTerm('');
    setVisibleStockCount(INITIAL_VISIBLE_STOCKS);
  }, [formData.sourceWarehouseId]);

  const fetchWarehouses = async () => {
    try {
      console.log('Fetching warehouses from /api/warehouses...');
      const response = await axios.get('/api/warehouses');
      console.log('Warehouses API response:', response.data);

      if (!response.data || !Array.isArray(response.data)) {
        console.error('Invalid warehouses response format:', response.data);
        setError('Depo verisi hatalı formatta');
        setWarehouses([]);
        return;
      }

      if (response.data.length === 0) {
        console.error('No warehouses found in database');
        setError('Sistemde hiç depo bulunamadı. Lütfen önce Depolar sayfasından depo ekleyin.');
        setWarehouses([]);
        return;
      }

      // Log all warehouses for debugging
      console.log('🏭 RAW API Response:');
      console.table(
        response.data.map((w) => ({
          id: w.id,
          name: w.name,
          location: w.location,
          isActive: w.isActive,
          type: typeof w.isActive,
          raw: JSON.stringify(w.isActive),
        }))
      );

      console.log('🔍 Full warehouse objects:', response.data);

      // TEMPORARY FIX: Show ALL warehouses for now (no filtering)
      // TODO: Fix isActive filtering logic after testing
      console.log('⚠️ TEMPORARILY SHOWING ALL WAREHOUSES (active filtering disabled for testing)');

      const activeWarehouses = response.data; // Show all warehouses temporarily

      /* ORIGINAL FILTERING (commented out for debugging):
      const activeWarehouses = response.data.filter(w => {
        const shouldExclude = w.isActive === false;
        const shouldInclude = !shouldExclude;
        console.log(`Warehouse ${w.id} (${w.name}): isActive=${JSON.stringify(w.isActive)}, shouldExclude=${shouldExclude}, INCLUDING=${shouldInclude}`);
        return shouldInclude;
      });
      */

      console.log(`✅ Total warehouses: ${response.data.length}, Showing: ${activeWarehouses.length}`);
      console.log('Warehouses to display:', activeWarehouses);
      setWarehouses(activeWarehouses);

      if (activeWarehouses.length === 0) {
        setError('Sistemde hiç depo bulunamadı. Lütfen Depolar sayfasından depo ekleyin.');
      }
    } catch (error) {
      console.error('❌ Error fetching warehouses:', error);
      console.error('Error details:', error.response?.data, error.response?.status, error.message);

      let errorMessage = 'Depolar yüklenirken hata oluştu';
      if (error.response) {
        errorMessage += `: ${error.response.status} - ${error.response.data || error.response.statusText}`;
      } else if (error.request) {
        errorMessage +=
          ": Backend sunucusuna ulaşılamıyor. Lütfen backend'in çalıştığından emin olun (http://localhost:8080)";
      } else {
        errorMessage += `: ${error.message}`;
      }

      setError(errorMessage);
      setWarehouses([]);
    }
  };

  const fetchProducts = async () => {
    try {
      console.log('Fetching products from /api/products...');
      const response = await axios.get('/api/products');
      console.log('Products API response:', response.data?.length, 'products');
      setProducts(response.data || []);
    } catch (error) {
      console.error('Error fetching products:', error);
      console.error('Error details:', error.response?.data, error.message);
      setProducts([]);
    }
  };

  const getProductDetails = useCallback(
    (productId) => {
      const numericId = parseInt(productId);
      const stockRecord = warehouseStocks.find((s) => s.product?.id === numericId);
      if (stockRecord) {
        return {
          name: stockRecord.product?.name,
          sku: stockRecord.product?.sku,
        };
      }
      if (stock?.product?.id === numericId) {
        return {
          name: stock.product.name,
          sku: stock.product.sku,
        };
      }
      const fallback = products.find((p) => p.id === numericId);
      if (fallback) {
        return { name: fallback.name, sku: fallback.sku };
      }
      return { name: 'Ürün', sku: '' };
    },
    [warehouseStocks, stock, products]
  );

  const getAvailableForStock = useCallback(
    (stockId, productId) => {
      if (stockId) {
        const matchByStock = warehouseStocks.find((s) => String(s.id) === String(stockId));
        if (matchByStock) {
          return calculateAvailableQuantity(matchByStock);
        }
      }
      if (productId) {
        const numericId = parseInt(productId);
        const matchByProduct = warehouseStocks.find((s) => s.product?.id === numericId);
        if (matchByProduct) {
          return calculateAvailableQuantity(matchByProduct);
        }
        if (
          stock?.product?.id === numericId &&
          stock?.warehouse?.id === parseInt(formData.sourceWarehouseId)
        ) {
          return calculateAvailableQuantity(stock);
        }
      }
      return 0;
    },
    [warehouseStocks, stock, formData.sourceWarehouseId, calculateAvailableQuantity]
  );

  const handleItemFormChange = (field, value) => {
    setItemForm((prev) => ({ ...prev, [field]: value }));
    if (validationErrors[field]) {
      setValidationErrors((prev) => ({ ...prev, [field]: '' }));
    }
    if (validationErrors.transferItems) {
      setValidationErrors((prev) => ({ ...prev, transferItems: '' }));
    }
  };

  /**
   * Picking an account fills in whatever the shipment form still needs; clearing it only drops
   * the link, leaving the typed name/phone/address untouched.
   */
  const pickLinkedCustomer = async (customer) => {
    setLinkedCustomer(customer);
    if (!customer) return;
    const fullName = `${customer.firstName || ''} ${customer.lastName || ''}`.trim();
    setFormData((prev) => ({
      ...prev,
      customerFullName: fullName || prev.customerFullName,
      customerPhone: customer.phone ? formatPhoneInputValue(customer.phone) : prev.customerPhone,
    }));
    try {
      const response = await axios.get(`/api/admin/customers/${customer.id}/addresses`);
      const address = (response.data || []).find((a) => a.default) || response.data?.[0];
      if (!address) return;
      const line = [address.addressLine, address.district, address.city].filter(Boolean).join(', ');
      setFormData((prev) => ({ ...prev, customerAddress: prev.customerAddress || line }));
    } catch (_) {
      /* Address stays manual. */
    }
  };

  /** Fills the driver fields from a directory entry; they stay editable afterwards. */
  const applyDriver = (driver) => {
    setFormData((prev) => ({
      ...prev,
      driverName: driver.name || prev.driverName,
      driverTcId: driver.tcId || prev.driverTcId,
      driverPhone: driver.phone ? formatPhoneInputValue(driver.phone) : prev.driverPhone,
      vehiclePlate: driver.vehiclePlate || prev.vehiclePlate,
    }));
    setSelectedDriverId(driver.id || null);
    setValidationErrors((prev) => ({
      ...prev,
      driverName: undefined,
      driverTcId: undefined,
      driverPhone: undefined,
      vehiclePlate: undefined,
    }));
    showToast(`${driver.name} seçildi.`, 'success');
  };

  /** Plate comes from the vehicle directory; clearing it empties the field. */
  const applyVehicle = (vehicle) => {
    setFormData((prev) => ({ ...prev, vehiclePlate: vehicle?.plate || '' }));
    setValidationErrors((prev) => ({ ...prev, vehiclePlate: undefined }));
  };

  /** Fills the recipient fields from a previous delivery to the same person. */
  const applyPastCustomer = (customer) => {
    setFormData((prev) => ({
      ...prev,
      customerFullName: customer.name || prev.customerFullName,
      customerPhone: customer.phone ? formatPhoneInputValue(customer.phone) : prev.customerPhone,
      customerAddress: customer.address || prev.customerAddress,
    }));
    setValidationErrors((prev) => ({
      ...prev,
      customerFullName: undefined,
      customerPhone: undefined,
      customerAddress: undefined,
    }));
    showToast(`${customer.name} bilgileri dolduruldu.`, 'success');
  };

  const handleAddItem = () => {
    const productId = itemForm.productId;
    const stockId = itemForm.stockId;
    const quantity = parseInt(itemForm.quantity, 10);
    const errors = {};

    if (!productId || !stockId) {
      errors.itemProductId = 'Stok seçiniz';
    }
    if (!quantity || quantity <= 0) {
      errors.itemQuantity = 'Geçerli bir miktar giriniz';
    }

    const selectedStock = stockId ? warehouseStocks.find((s) => String(s.id) === String(stockId)) : null;

    if (selectedStock) {
      const available = calculateAvailableQuantity(selectedStock);
      const existing = transferItems.find((item) => item.stockId === String(stockId));
      const alreadySelected = existing ? existing.quantity : 0;
      if (available <= 0) {
        errors.itemProductId = 'Bu stokta ürün bulunmuyor';
      } else if (quantity && quantity + alreadySelected > available) {
        errors.itemQuantity = `Maksimum ${available - alreadySelected} adet eklenebilir`;
      }
    }

    if (Object.keys(errors).length > 0) {
      setValidationErrors((prev) => ({ ...prev, ...errors }));
      return;
    }

    const numericProductId = parseInt(productId);
    const available = selectedStock
      ? calculateAvailableQuantity(selectedStock)
      : getAvailableForStock(stockId, productId);
    const details = selectedStock
      ? { name: selectedStock.product?.name || 'Ürün', sku: selectedStock.product?.sku || '' }
      : getProductDetails(productId);

    setTransferItems((prev) => {
      const exists = prev.find((item) => item.stockId === String(stockId));
      if (exists) {
        return prev.map((item) =>
          item.stockId === String(stockId)
            ? { ...item, quantity: item.quantity + quantity, unconfirmed: false }
            : item
        );
      }
      return [
        ...prev,
        {
          stockId: String(stockId),
          productId: numericProductId,
          productName: details.name,
          sku: details.sku,
          quantity,
          availableQuantity: available,
        },
      ];
    });
    setItemForm({ productId: '', stockId: '', quantity: '' });
    setValidationErrors((prev) => ({ ...prev, itemProductId: '', itemQuantity: '' }));
  };

  const handleRemoveItem = (stockId) => {
    const key = String(stockId);
    setTransferItems((prev) => prev.filter((item) => item.stockId !== key));
    setItemPhotos((prev) => {
      if (!prev[key]) return prev;
      const copy = { ...prev };
      delete copy[key];
      return copy;
    });
    setPhotoUploads((prev) => {
      if (!prev[key]) return prev;
      const copy = { ...prev };
      delete copy[key];
      return copy;
    });
    setPendingItemPhotos((prev) => {
      if (!prev[key]) return prev;
      const copy = { ...prev };
      delete copy[key];
      return copy;
    });
  };

  const handleRemovePhoto = async (stockId) => {
    const key = String(stockId);
    const photoInfo = itemPhotos[key];
    if (!photoInfo) {
      return;
    }

    // If the transfer is not created yet or the photo is still pending, just clear local state
    if (!photoInfo.itemId || photoInfo.pending) {
      setItemPhotos((prev) => {
        const copy = { ...prev };
        delete copy[key];
        return copy;
      });
      setPendingItemPhotos((prev) => {
        const copy = { ...prev };
        delete copy[key];
        return copy;
      });
      showToast('Fotoğraf kaldırıldı.', 'warning');
      return;
    }

    try {
      const headers = await requireAdminSecurityHeaders();
      await axios.delete(`/api/stock-transfer-items/${photoInfo.itemId}/photo`, { headers });
      setItemPhotos((prev) => {
        const copy = { ...prev };
        delete copy[key];
        return copy;
      });
      showToast('Fotoğraf kaldırıldı.', 'success');
    } catch (e) {
      if (e?.message?.startsWith('ADMIN_SECURITY')) return;
      console.error('Failed to delete transfer item photo', e);
      showToast('Fotoğraf silinirken hata oluştu.', 'error');
    }
  };

  const handlePhotoFileChange = async (stockId, file) => {
    if (!file) {
      return;
    }

    const key = String(stockId);

    setPhotoUploads((prev) => ({
      ...prev,
      [key]: { loading: true, error: null, optimizing: true },
    }));

    try {
      const optimizedFile = await compressImage(file, {
        maxWidth: 1920,
        maxHeight: 1920,
        quality: 0.75,
        mimeType: file.type && file.type.startsWith('image/') ? file.type : 'image/jpeg',
      });

      // If the transfer is not created yet, store the file temporarily
      const localUrl = URL.createObjectURL(optimizedFile);

      if (!createdTransferId) {
        setPendingItemPhotos((prev) => ({
          ...prev,
          [key]: optimizedFile,
        }));
        setItemPhotos((prev) => ({
          ...prev,
          [key]: {
            itemId: null,
            meta: { localUrl },
            pending: true,
          },
        }));
        setPhotoUploads((prev) => ({
          ...prev,
          [key]: { loading: false, error: null, optimizing: false },
        }));
        showToast('Fotoğraf seçildi, transfer oluşturulduğunda otomatik yüklenecek.', 'warning');
        return;
      }

      // If the transfer has been created, upload directly
      const transferResp = await axios.get(`/api/stock-transfers/${createdTransferId}`);
      const transfer = transferResp.data;
      const item = (transfer.items || []).find((i) => String(i.stockId) === key);
      if (!item) {
        throw new Error('Fotoğraf eklenecek transfer satırı bulunamadı');
      }

      const formData = new FormData();
      formData.append('file', optimizedFile);

      await axios.post(`/api/stock-transfer-items/${item.id}/photo`, formData, {
        headers: { 'Content-Type': 'multipart/form-data' },
      });

      const metaResp = await axios.get(`/api/stock-transfer-items/${item.id}/photo`);

      setItemPhotos((prev) => ({
        ...prev,
        [key]: {
          itemId: item.id,
          meta: metaResp.data,
          loading: false,
          error: null,
        },
      }));

      setPhotoUploads((prev) => ({
        ...prev,
        [key]: { loading: false, error: null, optimizing: false },
      }));
      showToast('Fotoğraf başarıyla yüklendi.', 'success');
    } catch (e) {
      console.error('Photo upload failed', e);
      setPhotoUploads((prev) => ({
        ...prev,
        [key]: { loading: false, error: 'Fotoğraf yüklenirken hata oluştu', optimizing: false },
      }));
      showToast('Fotoğraf yüklenemedi. Lütfen tekrar deneyin.', 'error');
    }
  };

  const handleItemQuantityUpdate = (productId, value, stockId) => {
    const numericValue = parseInt(value, 10);
    setTransferItems((prev) =>
      prev.map((item) => {
        if (stockId) {
          if (item.stockId !== String(stockId)) return item;
        } else if (item.productId !== productId) {
          return item;
        }
        const available = item.availableQuantity ?? getAvailableForStock(item.stockId, productId);
        const safeValue = Math.min(Math.max(isNaN(numericValue) ? 0 : numericValue, 0), available);
        return { ...item, quantity: safeValue, unconfirmed: false };
      })
    );
    if (validationErrors.transferItems) {
      setValidationErrors((prev) => ({ ...prev, transferItems: '' }));
    }
  };

  const handleChange = (e) => {
    const { name, value } = e.target;

    if (name === 'driverPhone' || name === 'customerPhone') {
      handlePhoneInput(name, value);
      return;
    }

    // If source warehouse changes, clear destination warehouse if it's the same
    if (name === 'sourceWarehouseId') {
      setFormData((prev) => {
        const newData = { ...prev, [name]: value };
        // Clear destination if it matches the new source
        if (String(prev.destinationWarehouseId) === String(value)) {
          newData.destinationWarehouseId = '';
        }
        return newData;
      });
      setTransferItems([]);
      setItemForm({ productId: '', quantity: '' });
    } else {
      setFormData((prev) => ({
        ...prev,
        [name]: value,
      }));
    }

    if (validationErrors[name]) {
      setValidationErrors((prev) => ({ ...prev, [name]: '' }));
    }
  };

  const handleTransferTypeChange = (type) => {
    if (lockCustomerDelivery && type !== 'CUSTOMER_DELIVERY') {
      return;
    }
    if (formData.transferType === type) return;
    setFormData((prev) => ({
      ...prev,
      transferType: type,
      destinationWarehouseId: type === 'CUSTOMER_DELIVERY' ? '' : prev.destinationWarehouseId,
      customerFullName: type === 'CUSTOMER_DELIVERY' ? prev.customerFullName : '',
      customerPhone: type === 'CUSTOMER_DELIVERY' ? prev.customerPhone : '',
      customerAddress: type === 'CUSTOMER_DELIVERY' ? prev.customerAddress : '',
    }));
    setValidationErrors({});
    setCurrentStep(1);
  };

  const validateStep = (step) => {
    const errors = {};
    const isCustomerTransfer = formData.transferType === 'CUSTOMER_DELIVERY';

    if (step === 1) {
      if (!formData.sourceWarehouseId) errors.sourceWarehouseId = 'Kaynak depo zorunludur';
      if (!isCustomerTransfer) {
        if (!formData.destinationWarehouseId) errors.destinationWarehouseId = 'Hedef depo zorunludur';
        if (String(formData.sourceWarehouseId) === String(formData.destinationWarehouseId)) {
          errors.destinationWarehouseId = 'Kaynak ve hedef depo farklı olmalıdır';
        }
      } else {
        if (!formData.customerFullName.trim()) errors.customerFullName = 'Müşteri adı zorunludur';
        if (!isPhoneComplete(formData.customerPhone)) {
          errors.customerPhone = 'Telefon numarası 10 haneli olmalıdır';
        }
        if (!formData.customerAddress.trim()) errors.customerAddress = 'Adres zorunludur';
      }
      if (transferItems.length === 0) {
        errors.transferItems = 'En az bir ürün eklemelisiniz';
      } else {
        transferItems.forEach((item) => {
          if (!item.quantity || item.quantity <= 0) {
            errors.transferItems = 'Her ürün için geçerli miktar giriniz';
          }
          const available = item.availableQuantity ?? getAvailableForStock(item.stockId, item.productId);
          if (available && item.quantity > available) {
            errors.transferItems = 'Ürün miktarları mevcut stoktan fazla olamaz';
          }
        });
      }
    } else if (step === 2) {
      if (!formData.driverName.trim()) errors.driverName = 'Şoför adı zorunludur';
      if (formData.driverName.trim().length < 3) errors.driverName = 'Şoför adı en az 3 karakter olmalıdır';
      if (!/^[0-9]{11}$/.test(formData.driverTcId)) errors.driverTcId = 'TC Kimlik No 11 haneli olmalıdır';
      if (!isPhoneComplete(formData.driverPhone)) errors.driverPhone = 'Telefon numarası 10 haneli olmalıdır';
      if (!formData.vehiclePlate.trim()) errors.vehiclePlate = 'Araç plakası zorunludur';
    }

    setValidationErrors(errors);
    return Object.keys(errors).length === 0;
  };

  const handleNext = () => {
    if (validateStep(currentStep)) {
      setCurrentStep(currentStep + 1);
    }
  };

  const handlePrevious = () => {
    setCurrentStep(currentStep - 1);
  };

  const handleSubmit = async (e) => {
    e.preventDefault();

    if (orderAllowance.retrying) return; // adetler birazdan değişebilir
    if (!validateStep(2)) return;

    // Warn before writing a second hand-over to a customer who already received something in
    // the last month, whether it went out as a shipment or as a manual stock reduction.
    if (formData.transferType === 'CUSTOMER_DELIVERY') {
      const proceed = await confirmCustomerActivity({
        name: formData.customerFullName,
        phone: formatPhoneForSubmit(formData.customerPhone),
      });
      if (!proceed) return;
    }

    setError(null);
    setLoading(true);

    // Show loading state for at least 1.5 seconds to let user see the summary
    await new Promise((resolve) => setTimeout(resolve, 1500));

    try {
      // Parse the datetime-local value as Turkey time and convert to ISO
      const parseDateInTurkeyTimezone = (dateTimeString) => {
        // dateTimeString format: "2024-10-23T10:28"
        // This is already in Turkey local time from the datetime-local input

        // Split the datetime string
        const [datePart, timePart] = dateTimeString.split('T');
        const [year, month, day] = datePart.split('-');
        const [hours, minutes] = timePart.split(':');

        // Since backend timezone is set to Europe/Istanbul (GMT+3),
        // we send the datetime as-is (without timezone offset)
        // Backend will interpret this as Turkey local time
        const isoString = `${year}-${month}-${day}T${hours}:${minutes}:00`;

        console.log('🕐 Datetime Conversion:');
        console.log('  Input (Turkey local):', dateTimeString);
        console.log('  Output (ISO for backend):', isoString);

        return isoString;
      };

      const transferData = {
        sourceWarehouseId: parseInt(formData.sourceWarehouseId),
        destinationWarehouseId:
          formData.transferType === 'WAREHOUSE' && formData.destinationWarehouseId
            ? parseInt(formData.destinationWarehouseId)
            : null,
        driverName: formData.driverName.trim(),
        driverTcId: formData.driverTcId.trim(),
        driverPhone: formatPhoneForSubmit(formData.driverPhone),
        vehiclePlate: formData.vehiclePlate.trim().toUpperCase(),
        notes: formData.notes.trim(),
        transferDate: parseDateInTurkeyTimezone(formData.transferDate),
        transferType: formData.transferType,
        items: transferItems.map((item) => ({
          productId: item.productId,
          stockId: item.stockId || null,
          quantity: item.quantity,
        })),
      };

      if (formData.transferType === 'CUSTOMER_DELIVERY') {
        transferData.customerFullName = formData.customerFullName.trim();
        transferData.customerPhone = formatPhoneForSubmit(formData.customerPhone);
        transferData.customerAddress = formData.customerAddress.trim();
        if (order?.id) transferData.orderId = order.id;
        transferData.customerId = linkedCustomer?.id || null;
      }

      const response = await axios.post('/api/stock-transfers', transferData);
      const newTransferId = response.data.id;
      setCreatedTransferId(newTransferId);
      const isApprovalRequest = response.data.approvalStatus === 'PENDING';

      // Wait another moment before transitioning to success (ensure smooth transition)
      await new Promise((resolve) => setTimeout(resolve, 800));

      setSubmitSuccess({ isApprovalRequest, id: newTransferId });
      setCurrentStep(4); // Move to success step

      // If there are pending photos, upload them after the transfer is created
      if (Object.keys(pendingItemPhotos).length > 0) {
        try {
          const transferResp = await axios.get(`/api/stock-transfers/${newTransferId}`);
          const transfer = transferResp.data;
          const items = transfer.items || [];

          const photoUploadErrors = [];
          for (const [stockIdStr, file] of Object.entries(pendingItemPhotos)) {
            const stockKey = stockIdStr;
            const item = items.find((i) => String(i.stockId) === stockKey);
            if (!item) {
              photoUploadErrors.push(`Stok ID ${stockKey} için transfer satırı bulunamadı`);
              continue;
            }

            try {
              const optimizedFile = await compressImage(file, {
                maxWidth: 1920,
                maxHeight: 1920,
                quality: 0.75,
                mimeType: 'image/jpeg',
              });

              const formData = new FormData();
              formData.append('file', optimizedFile);

              await axios.post(`/api/stock-transfer-items/${item.id}/photo`, formData, {
                headers: { 'Content-Type': 'multipart/form-data' },
              });
            } catch (itemPhotoErr) {
              const productName = item.product?.name || `Stok ID ${stockKey}`;
              const errorMsg =
                itemPhotoErr?.response?.data?.message ||
                itemPhotoErr?.response?.data?.error ||
                itemPhotoErr?.message ||
                'Bilinmeyen hata';
              photoUploadErrors.push(`${productName}: ${errorMsg}`);
              console.error(`Error uploading photo for stock ${stockKey} (item ${item.id}):`, itemPhotoErr);
            }
          }

          // Clear the pending photos and load the metadata
          setPendingItemPhotos({});
          await loadItemPhotoMeta(newTransferId);

          // Inform the user if there were errors
          if (photoUploadErrors.length > 0) {
            const errorCount = photoUploadErrors.length;
            const totalPhotos = Object.keys(pendingItemPhotos).length;
            const successCount = totalPhotos - errorCount;

            let message = '';
            if (successCount > 0) {
              message = `Transfer başarıyla oluşturuldu. ${successCount} fotoğraf yüklendi. `;
            } else {
              message = 'Transfer başarıyla oluşturuldu. ';
            }

            if (errorCount > 0) {
              message += `${errorCount} fotoğraf yüklenirken sorun oluştu: ${photoUploadErrors.join('; ')}`;
              showToast(message, 'warning', 8000);
            } else {
              showToast('Transfer başarıyla oluşturuldu ve tüm fotoğraflar yüklendi.', 'success', 5000);
            }
          } else {
            showToast('Transfer başarıyla oluşturuldu ve tüm fotoğraflar yüklendi.', 'success', 5000);
          }
        } catch (photoErr) {
          console.error('Pending transfer photos could not be uploaded', photoErr);
          const errorMsg =
            photoErr?.response?.data?.message ||
            photoErr?.response?.data?.error ||
            photoErr?.message ||
            'Bilinmeyen hata';
          showToast(
            `Transfer başarıyla oluşturuldu, ancak fotoğraflar yüklenirken bir sorun oluştu: ${errorMsg}`,
            'warning',
            8000
          );
        }
      } else {
        // Load the metadata anyway (for photos added later)
        await loadItemPhotoMeta(newTransferId);
      }

      setLoading(false);
      // Don't call onSuccess() immediately - let user see success message
    } catch (error) {
      console.error('Error creating transfer:', error);
      setError(error.response?.data || 'Transfer oluşturulurken hata oluştu');
      setLoading(false);
    }
  };

  const handleClose = () => {
    if (submitSuccess) {
      onSuccess(); // Refresh data when closing after success
    }
    onClose();
  };

  const isCustomerTransfer = formData.transferType === 'CUSTOMER_DELIVERY';
  const canChangeTransferType = !lockCustomerDelivery;
  const sourceWarehouse = warehouses.find((w) => w.id === parseInt(formData.sourceWarehouseId));
  const isEmanetSource = sourceWarehouse?.warehouseType === 'EMANET_DEPO';
  const destinationWarehouse = !isCustomerTransfer
    ? warehouses.find((w) => w.id === parseInt(formData.destinationWarehouseId))
    : null;
  const formattedDriverPhone = formatPhoneForDisplay(formData.driverPhone);
  const formattedCustomerPhone = formatPhoneForDisplay(formData.customerPhone);
  const totalTransferQuantity = transferItems.reduce((sum, item) => sum + (item.quantity || 0), 0);
  const filteredWarehouseStocks = useMemo(() => {
    if (!stockSearchTerm.trim()) return warehouseStocks;
    const q = stockSearchTerm.trim().toLocaleLowerCase('tr-TR');
    return warehouseStocks.filter((stockItem) => {
      const name = stockItem.product?.name ? stockItem.product.name.toLocaleLowerCase('tr-TR') : '';
      const sku = stockItem.product?.sku ? stockItem.product.sku.toLocaleLowerCase('tr-TR') : '';
      const barcode = stockItem.product?.barcode ? stockItem.product.barcode.toLocaleLowerCase('tr-TR') : '';
      const customer =
        isEmanetSource && stockItem.customerName ? stockItem.customerName.toLocaleLowerCase('tr-TR') : '';
      return name.includes(q) || sku.includes(q) || barcode.includes(q) || customer.includes(q);
    });
  }, [warehouseStocks, stockSearchTerm, isEmanetSource]);
  useEffect(() => {
    setVisibleStockCount(INITIAL_VISIBLE_STOCKS);
  }, [stockSearchTerm, filteredWarehouseStocks.length]);
  const limitedStockList = useMemo(
    () => filteredWarehouseStocks.slice(0, visibleStockCount),
    [filteredWarehouseStocks, visibleStockCount]
  );
  const hasMoreStocks = filteredWarehouseStocks.length > visibleStockCount;

  const steps = submitSuccess
    ? [
        { number: 1, title: 'Transfer Detayları', icon: 'fa-boxes' },
        { number: 2, title: 'Taşıma Bilgileri', icon: 'fa-truck' },
        { number: 3, title: 'Özet & Onay', icon: 'fa-check-circle' },
        { number: 4, title: 'Tamamlandı', icon: 'fa-check-double' },
      ]
    : [
        { number: 1, title: 'Transfer Detayları', icon: 'fa-boxes' },
        { number: 2, title: 'Taşıma Bilgileri', icon: 'fa-truck' },
        { number: 3, title: 'Özet & Onay', icon: 'fa-check-circle' },
      ];

  return (
    <>
      {activityDialog}
      <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(0,0,0,0.6)' }}>
        <div className="modal-dialog modal-xl modal-dialog-centered">
          <div className="modal-content shadow-lg">
            <div
              className="modal-header bg-gradient text-white"
              style={{ background: 'linear-gradient(135deg, #667eea 0%, #764ba2 100%)' }}
            >
              <div>
                <h5 className="modal-title mb-1">
                  <i className="fas fa-exchange-alt me-2"></i>
                  Şubeler Arası Ürün Transferi
                </h5>
                <small className="opacity-75">Güvenli ve hızlı stok transferi</small>
              </div>
              <button
                type="button"
                className="btn-close btn-close-white"
                onClick={handleClose}
                disabled={loading && !submitSuccess}
              ></button>
            </div>

            {/* Progress Steps */}
            <div className="px-4 pt-4 pb-2">
              <div className="d-flex justify-content-between align-items-center position-relative mb-3">
                <div
                  className="position-absolute w-100 top-50 start-0"
                  style={{ height: '2px', background: '#e9ecef', zIndex: 0 }}
                >
                  <div
                    className={`h-100 transition-all ${submitSuccess ? 'bg-success' : 'bg-primary'}`}
                    style={{
                      width: `${((currentStep - 1) / (steps.length - 1)) * 100}%`,
                      transition: 'width 0.3s ease',
                    }}
                  ></div>
                </div>
                {steps.map((step) => (
                  <div
                    key={step.number}
                    className="text-center position-relative"
                    style={{ zIndex: 1, flex: 1 }}
                  >
                    <div
                      className={`mx-auto rounded-circle d-flex align-items-center justify-content-center ${
                        currentStep >= step.number
                          ? submitSuccess && step.number === 4
                            ? 'bg-success text-white'
                            : 'bg-primary text-white'
                          : 'bg-light text-muted'
                      }`}
                      style={{
                        width: '50px',
                        height: '50px',
                        transition: 'all 0.3s ease',
                        border: '3px solid white',
                      }}
                    >
                      <i className={`fas ${step.icon} fa-lg`}></i>
                    </div>
                    <div
                      className={`mt-2 small fw-bold ${
                        currentStep >= step.number
                          ? submitSuccess && step.number === 4
                            ? 'text-success'
                            : 'text-primary'
                          : 'text-muted'
                      }`}
                    >
                      {step.title}
                    </div>
                  </div>
                ))}
              </div>
            </div>

            <form onSubmit={handleSubmit}>
              <div className="modal-body" style={{ minHeight: '400px' }}>
                {loadingData && (
                  <div className="alert alert-info" role="alert">
                    <div className="d-flex align-items-center">
                      <div className="spinner-border spinner-border-sm me-2" role="status">
                        <span className="visually-hidden">Yükleniyor...</span>
                      </div>
                      <strong>Depolar ve ürünler yükleniyor...</strong>
                    </div>
                  </div>
                )}

                {error && (
                  <div className="alert alert-danger alert-dismissible fade show" role="alert">
                    <i className="fas fa-exclamation-triangle me-2"></i>
                    <strong>Hata!</strong> {error}
                    <button type="button" className="btn-close" onClick={() => setError(null)}></button>
                  </div>
                )}

                {order && (
                  <div className="alert alert-primary d-flex align-items-start gap-2" role="status">
                    <i className="fas fa-receipt mt-1"></i>
                    <div>
                      <strong>{order.orderNumber}</strong> siparişinin sevkiyatı hazırlanıyor.
                      <div className="small">
                        Siparişin tamamı yola çıkınca durumu <strong>Kargoda</strong>, tamamı teslim edilince{' '}
                        <strong>Teslim Edildi</strong> olur; bir kısmı çıkarsa değişmez. Siparişte rezerve
                        edilen stok bu sevkiyat için kullanılabilir.
                      </div>
                    </div>
                  </div>
                )}

                {order && !submitSuccess && orderAllowance.status === 'error' && (
                  <div
                    className="alert alert-warning d-flex align-items-center justify-content-between gap-2"
                    role="alert"
                  >
                    <span>
                      Siparişin ayrılmış ürünleri yüklenemedi. Adetleri siparişin kalanına göre kontrol edin.
                    </span>
                    <button
                      type="button"
                      className="btn btn-sm btn-outline-secondary flex-shrink-0"
                      onClick={fetchOrderAllowance}
                      disabled={orderAllowance.retrying || loading || activityChecking}
                    >
                      {orderAllowance.retrying ? 'Yükleniyor...' : 'Yeniden dene'}
                    </button>
                  </div>
                )}

                {!submitSuccess && mismatches.length > 0 && (
                  <div className="alert alert-warning" role="alert">
                    Siparişin kalanından farklı adet var:{' '}
                    {mismatches
                      .map((item) => `${item.productName} (listede ${item.listed}, kalan ${item.remaining})`)
                      .join(', ')}
                    . Bilerek değiştirmediyseniz adedi düzeltin.
                  </div>
                )}

                {/* Step 1: Transfer Details */}
                {currentStep === 1 && (
                  <div style={{ animation: 'fadeIn 0.3s ease-in' }}>
                    <h5 className="mb-3 text-primary">
                      <i className="fas fa-boxes me-2"></i>
                      Transfer Detaylarını Belirleyin
                    </h5>
                    <div className="row g-3 mb-4">
                      {transferTypeOptions.map((option) => {
                        const isActive = formData.transferType === option.key;
                        const disabled = lockCustomerDelivery && option.key !== 'CUSTOMER_DELIVERY';
                        return (
                          <div className="col-md-6" key={option.key}>
                            <button
                              type="button"
                              className={`transfer-type-toggle w-100 ${isActive ? 'active' : ''}`}
                              onClick={() => handleTransferTypeChange(option.key)}
                              disabled={disabled}
                            >
                              <div className="d-flex align-items-center">
                                <div className={`transfer-type-icon me-3 ${isActive ? 'active' : ''}`}>
                                  <i className={`fas ${option.icon}`}></i>
                                </div>
                                <div>
                                  <div className="fw-bold transfer-type-title">{option.label}</div>
                                  <small className="transfer-type-hint">{option.hint}</small>
                                </div>
                              </div>
                            </button>
                          </div>
                        );
                      })}
                    </div>
                    {!canChangeTransferType && (
                      <div className="alert alert-info py-2 mb-3">
                        <i className="fas fa-info-circle me-2"></i>
                        Rolünüz gereği sadece müşteri sevkiyat transferi oluşturabilirsiniz.
                      </div>
                    )}

                    <div className="row g-3">
                      <div className="col-md-6">
                        <label className="form-label fw-bold">
                          <i className="fas fa-warehouse text-danger me-1"></i>
                          Kaynak Depo *
                          <i className="fas fa-info-circle ms-1 text-muted" title="Stokun alınacağı depo"></i>
                        </label>
                        <select
                          className={`form-select form-select-lg ${validationErrors.sourceWarehouseId ? 'is-invalid' : formData.sourceWarehouseId ? 'is-valid' : ''}`}
                          name="sourceWarehouseId"
                          value={formData.sourceWarehouseId}
                          onChange={handleChange}
                          required
                          disabled={!!stock || warehouses.length === 0}
                        >
                          <option value="">
                            {warehouses.length === 0
                              ? '-- Depo yükleniyor... --'
                              : '-- Kaynak depo seçiniz --'}
                          </option>
                          {warehouses.map((warehouse) => (
                            <option key={warehouse.id} value={warehouse.id}>
                              📍 {warehouse.name} - {warehouse.location}
                            </option>
                          ))}
                        </select>
                        {validationErrors.sourceWarehouseId && (
                          <div className="invalid-feedback">{validationErrors.sourceWarehouseId}</div>
                        )}
                        {sourceWarehouse && !validationErrors.sourceWarehouseId && (
                          <small className="text-success d-block mt-1">
                            <i className="fas fa-check-circle me-1"></i>
                            {sourceWarehouse.location}
                          </small>
                        )}
                        {warehouses.length === 0 && !stock && (
                          <small className="text-danger d-block mt-1">
                            <i className="fas fa-exclamation-circle me-1"></i>
                            Aktif depo bulunamadı. Lütfen önce depo ekleyin.
                          </small>
                        )}
                        {isEmanetSource && (
                          <small className="text-warning d-block mt-1">
                            <i className="fas fa-info-circle me-1"></i>
                            Emanet depo: listedeki stoklarda müşteri adı/telefonu gösterilir ve aramada
                            müşteri adına göre de arama yapılır.
                          </small>
                        )}
                      </div>

                      {!isCustomerTransfer ? (
                        <div className="col-md-6">
                          <label className="form-label fw-bold">
                            <i className="fas fa-warehouse text-success me-1"></i>
                            Hedef Depo *
                            <i
                              className="fas fa-info-circle ms-1 text-muted"
                              title="Stokun gönderileceği depo"
                            ></i>
                          </label>
                          <select
                            className={`form-select form-select-lg ${validationErrors.destinationWarehouseId ? 'is-invalid' : formData.destinationWarehouseId ? 'is-valid' : ''}`}
                            name="destinationWarehouseId"
                            value={formData.destinationWarehouseId}
                            onChange={handleChange}
                            required={!isCustomerTransfer}
                            disabled={!formData.sourceWarehouseId || warehouses.length === 0}
                          >
                            <option value="">
                              {!formData.sourceWarehouseId
                                ? '-- Önce kaynak depo seçiniz --'
                                : warehouses.length === 0
                                  ? '-- Depo bulunamadı --'
                                  : '-- Hedef depo seçiniz --'}
                            </option>
                            {warehouses
                              .filter((w) => String(w.id) !== String(formData.sourceWarehouseId))
                              .map((warehouse) => (
                                <option key={warehouse.id} value={warehouse.id}>
                                  📍 {warehouse.name} - {warehouse.location}
                                </option>
                              ))}
                          </select>
                          {validationErrors.destinationWarehouseId && (
                            <div className="invalid-feedback">{validationErrors.destinationWarehouseId}</div>
                          )}
                          {destinationWarehouse && !validationErrors.destinationWarehouseId && (
                            <small className="text-success d-block mt-1">
                              <i className="fas fa-check-circle me-1"></i>
                              {destinationWarehouse.location}
                            </small>
                          )}
                          {warehouses.length === 0 && (
                            <small className="text-danger d-block mt-1">
                              <i className="fas fa-exclamation-circle me-1"></i>
                              Aktif depo bulunamadı. Lütfen önce depo ekleyin.
                            </small>
                          )}
                        </div>
                      ) : (
                        <div className="col-12">
                          <div className="card border-info shadow-sm">
                            <div className="card-header bg-info text-white d-flex align-items-center">
                              <i className="fas fa-shipping-fast me-2"></i>
                              <div>
                                <strong>Müşteri İletişim Bilgileri</strong>
                                <div className="small opacity-75">
                                  Teslimat adresi ve iletişim detaylarını eksiksiz doldurun
                                </div>
                              </div>
                            </div>
                            <div className="card-body">
                              <div className="row g-3">
                                <div className="col-12">
                                  <label className="form-label fw-bold">
                                    <i className="fas fa-clock-rotate-left text-info me-1"></i>
                                    Önceki sevkiyatlardan müşteri seç
                                    <span className="text-muted fw-normal ms-1">(isteğe bağlı)</span>
                                  </label>
                                  <PastCustomerPicker onPick={applyPastCustomer} />
                                </div>
                                <div className="col-12">
                                  <label className="form-label fw-bold">
                                    <i className="fas fa-address-card text-info me-1"></i>
                                    E-ticaret müşteri kaydı
                                    <span className="text-muted fw-normal ms-1">(isteğe bağlı)</span>
                                  </label>
                                  <CustomerLinkPicker
                                    customer={linkedCustomer}
                                    onPick={pickLinkedCustomer}
                                    hint="Alıcı sitede kayıtlıysa eşleştirin; kayıtlı değilse boş bırakın, sonradan da eşleştirebilirsiniz."
                                  />
                                </div>
                                <div className="col-md-6">
                                  <label className="form-label fw-bold">
                                    <i className="fas fa-user-tag text-info me-1"></i>
                                    Müşteri Adı Soyadı *
                                  </label>
                                  <input
                                    type="text"
                                    className={`form-control form-control-lg ${validationErrors.customerFullName ? 'is-invalid' : formData.customerFullName ? 'is-valid' : ''}`}
                                    name="customerFullName"
                                    value={formData.customerFullName}
                                    onChange={handleChange}
                                    onBlur={(e) =>
                                      setFormData((prev) => ({
                                        ...prev,
                                        customerFullName: toTitleCaseTr(e.target.value),
                                      }))
                                    }
                                    placeholder="Örn: Ayşe Koç"
                                    maxLength="150"
                                    required
                                    aria-describedby="customerNameHelp"
                                  />
                                  {validationErrors.customerFullName ? (
                                    <div className="invalid-feedback">
                                      {validationErrors.customerFullName}
                                    </div>
                                  ) : (
                                    <small id="customerNameHelp" className="text-muted">
                                      Fatura veya sevk irsaliyesinde yer alan tam isim
                                    </small>
                                  )}
                                </div>
                                <div className="col-md-6">
                                  <label className="form-label fw-bold">
                                    <i className="fas fa-phone-alt text-info me-1"></i>
                                    Müşteri Telefonu *
                                  </label>
                                  <div className="input-group input-group-lg phone-input-group">
                                    <span className="input-group-text">+90</span>
                                    <input
                                      type="tel"
                                      className={`form-control ${getPhoneValidationClass(formData.customerPhone, validationErrors.customerPhone)}`}
                                      name="customerPhone"
                                      value={formatPhoneInputValue(formData.customerPhone)}
                                      onChange={(e) => handlePhoneInput('customerPhone', e.target.value)}
                                      placeholder={PHONE_PLACEHOLDER}
                                      maxLength="13"
                                      inputMode="numeric"
                                    />
                                  </div>
                                  {validationErrors.customerPhone ? (
                                    <div className="invalid-feedback d-block">
                                      {validationErrors.customerPhone}
                                    </div>
                                  ) : (
                                    <small className="text-muted">
                                      Teslimat sırasında aranacak aktif numara
                                    </small>
                                  )}
                                </div>
                                <div className="col-12">
                                  <label className="form-label fw-bold">
                                    <i className="fas fa-map-marker-alt text-info me-1"></i>
                                    Teslimat Adresi *
                                  </label>
                                  <textarea
                                    className={`form-control ${validationErrors.customerAddress ? 'is-invalid' : formData.customerAddress ? 'is-valid' : ''}`}
                                    name="customerAddress"
                                    value={formData.customerAddress}
                                    onChange={handleChange}
                                    rows="4"
                                    placeholder="Mahalle, cadde, bina, daire, il / ilçe..."
                                    maxLength="500"
                                    required
                                    aria-describedby="customerAddressHelp"
                                  ></textarea>
                                  <div className="d-flex justify-content-between mt-1">
                                    {validationErrors.customerAddress ? (
                                      <div className="invalid-feedback d-block">
                                        {validationErrors.customerAddress}
                                      </div>
                                    ) : (
                                      <small id="customerAddressHelp" className="text-muted">
                                        Navigasyonun kolay bulabilmesi için il/ilçe ve referans noktalarını
                                        ekleyin
                                      </small>
                                    )}
                                    <small className="text-muted">
                                      {formData.customerAddress.length}/500
                                    </small>
                                  </div>
                                </div>
                                <div className="col-12">
                                  <div className="alert alert-light border d-flex align-items-start mb-0">
                                    <i className="fas fa-lightbulb text-warning fa-lg me-3 mt-1"></i>
                                    <div>
                                      <strong>İpucu:</strong> Teslim alacak kişinin adını, güvenlik kodu veya
                                      site giriş talimatı gibi bilgileri notlar alanında paylaşabilirsiniz.
                                    </div>
                                  </div>
                                </div>
                              </div>
                            </div>
                          </div>
                        </div>
                      )}

                      <div className="col-12">
                        <div className="card border-primary shadow-sm">
                          <div className="card-header bg-primary bg-gradient text-white d-flex align-items-center">
                            <i className="fas fa-boxes-stacked me-2"></i>
                            <div>
                              <strong>Ürün ve Miktar Seçimi</strong>
                              <div className="small opacity-75">
                                Kaynak depodaki stoklardan birden fazla ürün ekleyin
                              </div>
                            </div>
                          </div>
                          <div className="card-body">
                            {!formData.sourceWarehouseId ? (
                              <div className="alert alert-light border mb-0">
                                <i className="fas fa-info-circle me-2 text-primary"></i>
                                Önce kaynak depoyu seçerek stok listesini yükleyin.
                              </div>
                            ) : (
                              <>
                                <div className="row g-3">
                                  <div className="col-12">
                                    <label className="form-label fw-bold">
                                      <i className="fas fa-box text-primary me-1"></i>
                                      Depo Stokları
                                    </label>
                                    <div className="input-group input-group-lg mb-2">
                                      <span className="input-group-text bg-light">
                                        <i className="fas fa-search text-muted"></i>
                                      </span>
                                      <input
                                        type="text"
                                        className="form-control"
                                        placeholder="Ürün adı, SKU veya Müşteri ile ara..."
                                        value={stockSearchTerm}
                                        onChange={(e) => setStockSearchTerm(e.target.value)}
                                        disabled={stockLoading || !warehouseStocks.length}
                                      />
                                      {stockSearchTerm && (
                                        <button
                                          type="button"
                                          className="btn btn-outline-secondary"
                                          onClick={() => setStockSearchTerm('')}
                                          disabled={stockLoading}
                                        >
                                          Temizle
                                        </button>
                                      )}
                                    </div>
                                    <div className="d-flex justify-content-between small text-muted mb-2">
                                      <span>
                                        {warehouseStocks.length > 0
                                          ? `${warehouseStocks.length} ürün`
                                          : 'Stok listesi hazır değil'}
                                      </span>
                                      {stockSearchTerm && <span>{filteredWarehouseStocks.length} sonuç</span>}
                                    </div>
                                    {stockLoading ? (
                                      <div className="d-flex align-items-center gap-2 py-3">
                                        <span
                                          className="spinner-border spinner-border-sm text-primary"
                                          role="status"
                                          aria-hidden="true"
                                        ></span>
                                        <span className="text-muted">Stoklar yükleniyor...</span>
                                      </div>
                                    ) : (
                                      <>
                                        {filteredWarehouseStocks.length === 0 ? (
                                          <div className="alert alert-light border mt-2 py-3 mb-0">
                                            <i className="fas fa-info-circle me-2 text-primary"></i>
                                            {stockSearchTerm
                                              ? 'Arama kriterine uygun ürün bulunamadı. Farklı anahtar kelimeler deneyin.'
                                              : 'Bu depoda henüz stok bulunmuyor.'}
                                          </div>
                                        ) : (
                                          <>
                                            {/* Desktop Table View */}
                                            <div className="d-none d-md-block table-responsive border rounded shadow-sm bg-white">
                                              <table className="table table-hover table-sm mb-0">
                                                <thead className="table-light">
                                                  <tr>
                                                    <th style={{ width: '40px' }}></th>
                                                    <th>Ürün Adı</th>
                                                    <th>Stok Kodu</th>
                                                    {isEmanetSource && <th>Müşteri</th>}
                                                    <th className="text-center">Mevcut Stok</th>
                                                    <th className="text-center">İleri Teslim Satış</th>
                                                    <th className="text-center">Emanet</th>
                                                    <th className="text-center">Kullanılabilir</th>
                                                  </tr>
                                                </thead>
                                                <tbody>
                                                  {limitedStockList.map((stockItem) => {
                                                    const optionProductId = String(stockItem.product.id);
                                                    const optionStockId = String(stockItem.id);
                                                    const isSelected =
                                                      String(itemForm.stockId) === optionStockId;
                                                    const available = calculateAvailableQuantity(stockItem);
                                                    return (
                                                      <tr
                                                        key={stockItem.id}
                                                        className={isSelected ? 'table-primary' : ''}
                                                        style={{ cursor: 'pointer' }}
                                                        onClick={() => {
                                                          handleItemFormChange('productId', optionProductId);
                                                          handleItemFormChange('stockId', optionStockId);
                                                        }}
                                                      >
                                                        <td className="text-center">
                                                          {isSelected && (
                                                            <span className="badge bg-primary">
                                                              <i className="fas fa-check"></i>
                                                            </span>
                                                          )}
                                                        </td>
                                                        <td>
                                                          <div className="fw-semibold">
                                                            {stockItem.product.name}
                                                          </div>
                                                          {stockItem.product.brand?.name && (
                                                            <small className="text-muted d-block">
                                                              <i className="fas fa-copyright me-1"></i>
                                                              {stockItem.product.brand.name}
                                                            </small>
                                                          )}
                                                        </td>
                                                        <td>
                                                          <span className="badge text-bg-light border">
                                                            {stockItem.product.sku}
                                                          </span>
                                                        </td>
                                                        {isEmanetSource && (
                                                          <td>
                                                            {stockItem.customerName ? (
                                                              <>
                                                                <div className="fw-semibold">
                                                                  {stockItem.customerName}
                                                                </div>
                                                                {stockItem.customerPhone && (
                                                                  <small className="text-muted d-block">
                                                                    {stockItem.customerPhone}
                                                                  </small>
                                                                )}
                                                              </>
                                                            ) : (
                                                              <span className="text-muted">-</span>
                                                            )}
                                                          </td>
                                                        )}
                                                        <td className="text-center">
                                                          <span className="fw-bold">
                                                            {stockItem.quantity}
                                                          </span>
                                                        </td>
                                                        <td className="text-center">
                                                          <span
                                                            className={
                                                              stockItem.reservedQuantity > 0
                                                                ? 'text-warning fw-bold'
                                                                : 'text-muted'
                                                            }
                                                          >
                                                            {stockItem.reservedQuantity || 0}
                                                          </span>
                                                        </td>
                                                        <td className="text-center">
                                                          <span className="text-muted">
                                                            {stockItem.consignedQuantity || 0}
                                                          </span>
                                                        </td>
                                                        <td className="text-center">
                                                          <span
                                                            className={`badge ${available > 0 ? 'bg-success bg-opacity-10 text-success' : 'bg-danger bg-opacity-10 text-danger'}`}
                                                          >
                                                            {available}
                                                          </span>
                                                        </td>
                                                      </tr>
                                                    );
                                                  })}
                                                </tbody>
                                              </table>
                                            </div>

                                            {/* Mobile Card View */}
                                            <div className="d-md-none">
                                              <div
                                                className="d-flex flex-column gap-2"
                                                style={{ maxHeight: '60vh', overflowY: 'auto' }}
                                              >
                                                {limitedStockList.map((stockItem) => {
                                                  const optionProductId = String(stockItem.product.id);
                                                  const optionStockId = String(stockItem.id);
                                                  const isSelected =
                                                    String(itemForm.stockId) === optionStockId;
                                                  const available = calculateAvailableQuantity(stockItem);
                                                  return (
                                                    <div
                                                      key={stockItem.id}
                                                      className={`card border-2 shadow-sm ${isSelected ? 'border-primary bg-primary bg-opacity-10' : 'border-light'}`}
                                                      style={{
                                                        cursor: 'pointer',
                                                        transition: 'all 0.2s ease',
                                                        borderRadius: '8px',
                                                      }}
                                                      onClick={() => {
                                                        handleItemFormChange('productId', optionProductId);
                                                        handleItemFormChange('stockId', optionStockId);
                                                      }}
                                                    >
                                                      <div className="card-body p-2">
                                                        <div className="d-flex justify-content-between align-items-start mb-2">
                                                          <div
                                                            className="flex-grow-1 pe-2"
                                                            style={{ minWidth: 0 }}
                                                          >
                                                            <div
                                                              className="fw-bold mb-1"
                                                              style={{
                                                                fontSize: '0.9rem',
                                                                lineHeight: '1.3',
                                                              }}
                                                            >
                                                              {stockItem.product.name}
                                                            </div>
                                                            <div className="d-flex flex-wrap gap-1 align-items-center">
                                                              <span
                                                                className="badge bg-light text-dark border"
                                                                style={{
                                                                  fontSize: '0.7rem',
                                                                  padding: '0.25rem 0.5rem',
                                                                }}
                                                              >
                                                                <i className="fas fa-barcode me-1"></i>
                                                                {stockItem.product.sku}
                                                              </span>
                                                              {stockItem.product.brand?.name && (
                                                                <span
                                                                  className="badge bg-light text-dark border"
                                                                  style={{
                                                                    fontSize: '0.7rem',
                                                                    padding: '0.25rem 0.5rem',
                                                                  }}
                                                                >
                                                                  <i className="fas fa-copyright me-1"></i>
                                                                  {stockItem.product.brand.name.length > 12
                                                                    ? `${stockItem.product.brand.name.substring(0, 12)}...`
                                                                    : stockItem.product.brand.name}
                                                                </span>
                                                              )}
                                                              {isEmanetSource && stockItem.customerName && (
                                                                <span className="badge bg-dark">
                                                                  <i className="fas fa-user me-1"></i>
                                                                  {stockItem.customerName}
                                                                </span>
                                                              )}
                                                            </div>
                                                            {isEmanetSource && stockItem.customerPhone && (
                                                              <small className="text-muted d-block mt-1">
                                                                {stockItem.customerPhone}
                                                              </small>
                                                            )}
                                                          </div>
                                                          <div className="flex-shrink-0">
                                                            {isSelected && (
                                                              <span
                                                                className="badge bg-primary"
                                                                style={{
                                                                  fontSize: '0.75rem',
                                                                  padding: '0.4rem 0.6rem',
                                                                }}
                                                              >
                                                                <i className="fas fa-check"></i>
                                                              </span>
                                                            )}
                                                          </div>
                                                        </div>

                                                        <div className="row g-1 mb-1">
                                                          <div className="col-6">
                                                            <div
                                                              className="text-center p-2 bg-light rounded"
                                                              style={{ border: '1px solid #dee2e6' }}
                                                            >
                                                              <div
                                                                className="small text-muted mb-1"
                                                                style={{ fontSize: '0.7rem' }}
                                                              >
                                                                <i className="fas fa-cubes me-1"></i>
                                                                Mevcut
                                                              </div>
                                                              <div
                                                                className="fw-bold"
                                                                style={{ fontSize: '1rem' }}
                                                              >
                                                                {stockItem.quantity}
                                                              </div>
                                                            </div>
                                                          </div>
                                                          <div className="col-6">
                                                            <div
                                                              className={`text-center p-2 rounded ${available > 0 ? 'bg-success bg-opacity-10 border border-success' : 'bg-danger bg-opacity-10 border border-danger'}`}
                                                            >
                                                              <div
                                                                className="small mb-1"
                                                                style={{ fontSize: '0.7rem' }}
                                                              >
                                                                <i className="fas fa-check-circle me-1"></i>
                                                                Kullanılabilir
                                                              </div>
                                                              <div
                                                                className={`fw-bold ${available > 0 ? 'text-success' : 'text-danger'}`}
                                                                style={{ fontSize: '1rem' }}
                                                              >
                                                                {available}
                                                              </div>
                                                            </div>
                                                          </div>
                                                        </div>

                                                        <div className="row g-1">
                                                          <div className="col-6">
                                                            <div
                                                              className="text-center p-1 bg-light rounded"
                                                              style={{ border: '1px solid #dee2e6' }}
                                                            >
                                                              <div
                                                                className="small text-muted mb-0"
                                                                style={{ fontSize: '0.65rem' }}
                                                              >
                                                                <i className="fas fa-lock me-1"></i>
                                                                İleri Teslim Satış
                                                              </div>
                                                              <div
                                                                className={`fw-semibold ${stockItem.reservedQuantity > 0 ? 'text-warning' : 'text-muted'}`}
                                                                style={{ fontSize: '0.85rem' }}
                                                              >
                                                                {stockItem.reservedQuantity || 0}
                                                              </div>
                                                            </div>
                                                          </div>
                                                          <div className="col-6">
                                                            <div
                                                              className="text-center p-1 bg-light rounded"
                                                              style={{ border: '1px solid #dee2e6' }}
                                                            >
                                                              <div
                                                                className="small text-muted mb-0"
                                                                style={{ fontSize: '0.65rem' }}
                                                              >
                                                                <i className="fas fa-handshake me-1"></i>
                                                                Emanet
                                                              </div>
                                                              <div
                                                                className="fw-semibold text-muted"
                                                                style={{ fontSize: '0.85rem' }}
                                                              >
                                                                {stockItem.consignedQuantity || 0}
                                                              </div>
                                                            </div>
                                                          </div>
                                                        </div>
                                                      </div>
                                                    </div>
                                                  );
                                                })}
                                              </div>
                                            </div>
                                          </>
                                        )}
                                      </>
                                    )}
                                    {hasMoreStocks && (
                                      <button
                                        type="button"
                                        className="btn btn-light btn-sm w-100 mt-2 stock-load-more"
                                        onClick={() =>
                                          setVisibleStockCount((prev) => prev + INITIAL_VISIBLE_STOCKS)
                                        }
                                      >
                                        Daha fazla göster (
                                        {filteredWarehouseStocks.length - limitedStockList.length} ürün)
                                      </button>
                                    )}
                                    {validationErrors.itemProductId && (
                                      <div className="invalid-feedback d-block">
                                        {validationErrors.itemProductId}
                                      </div>
                                    )}
                                    {!itemForm.productId && filteredWarehouseStocks.length > 0 && (
                                      <small className="text-muted d-block mt-2">
                                        Bir ürünü seçmek için listeden üzerine tıklayın.
                                      </small>
                                    )}
                                  </div>
                                  <div className="col-12 col-md-4 col-lg-3">
                                    <label className="form-label fw-bold">
                                      <i className="fas fa-sort-numeric-up text-info me-1"></i>
                                      Eklenilecek Miktar
                                    </label>
                                    <input
                                      type="number"
                                      className={`form-control form-control-lg ${validationErrors.itemQuantity ? 'is-invalid' : ''}`}
                                      value={itemForm.quantity}
                                      min="1"
                                      onChange={(e) => handleItemFormChange('quantity', e.target.value)}
                                      placeholder="0"
                                      disabled={!formData.sourceWarehouseId}
                                    />
                                    {validationErrors.itemQuantity && (
                                      <div className="invalid-feedback">{validationErrors.itemQuantity}</div>
                                    )}
                                  </div>
                                  <div className="col-12 col-md-4 col-lg-3 d-flex align-items-end">
                                    <button
                                      type="button"
                                      className="btn btn-primary btn-lg w-100"
                                      onClick={handleAddItem}
                                      disabled={!formData.sourceWarehouseId || stockLoading}
                                    >
                                      <i className="fas fa-plus me-1"></i>
                                      Ekle
                                    </button>
                                  </div>
                                </div>

                                <div className="mt-4">
                                  {transferItems.length === 0 ? (
                                    <div className="alert alert-light border mb-0 d-flex align-items-center">
                                      <i className="fas fa-box-open text-muted fa-2x me-3"></i>
                                      <div>
                                        <strong>Henüz ürün eklemediniz.</strong>
                                        <div className="text-muted small">
                                          Stok listesinden ürün seçip "Ekle" butonuna basın.
                                        </div>
                                      </div>
                                    </div>
                                  ) : (
                                    <>
                                      <div className="table-responsive">
                                        <table className="table table-sm align-middle">
                                          <thead className="table-light">
                                            <tr>
                                              <th>Ürün</th>
                                              <th>SKU</th>
                                              <th className="text-center">Mevcut</th>
                                              <th className="text-center">Miktar</th>
                                              <th className="text-center">Fotoğraf</th>
                                              <th className="text-center">İşlem</th>
                                            </tr>
                                          </thead>
                                          <tbody>
                                            {transferItems.map((item) => {
                                              const photoInfo =
                                                itemPhotos[item.stockId] || itemPhotos[item.productId];
                                              const uploadState = photoUploads[item.stockId] || {
                                                loading: false,
                                                error: null,
                                              };
                                              return (
                                                <tr key={item.stockId || item.productId}>
                                                  <td>{item.productName}</td>
                                                  <td>
                                                    <span className="badge bg-light text-dark">
                                                      {item.sku}
                                                    </span>
                                                  </td>
                                                  <td className="text-center">
                                                    <span
                                                      className={`badge ${item.availableQuantity > 0 ? 'bg-success' : 'bg-danger'} bg-opacity-10 text-${item.availableQuantity > 0 ? 'success' : 'danger'}`}
                                                    >
                                                      {item.availableQuantity ?? 0}
                                                    </span>
                                                  </td>
                                                  <td className="text-center" style={{ maxWidth: '120px' }}>
                                                    <input
                                                      type="number"
                                                      className="form-control form-control-sm text-center"
                                                      value={item.quantity}
                                                      min="0"
                                                      max={item.availableQuantity || undefined}
                                                      onChange={(e) =>
                                                        handleItemQuantityUpdate(
                                                          item.productId,
                                                          e.target.value,
                                                          item.stockId
                                                        )
                                                      }
                                                    />
                                                  </td>
                                                  <td className="text-center" style={{ minWidth: '130px' }}>
                                                    <div className="d-flex flex-column align-items-center gap-1">
                                                      {photoInfo?.meta ? (
                                                        <>
                                                          <div
                                                            className="rounded border"
                                                            style={{
                                                              width: 64,
                                                              height: 64,
                                                              overflow: 'hidden',
                                                              cursor: 'pointer',
                                                            }}
                                                            title="Fotoğrafı görüntüle"
                                                            onClick={() => {
                                                              const url =
                                                                photoInfo.meta.viewUrl ||
                                                                photoInfo.meta.thumbnailUrl;
                                                              if (url) {
                                                                window.open(url, '_blank', 'noopener');
                                                              }
                                                            }}
                                                          >
                                                            <img
                                                              src={
                                                                photoInfo.meta.localUrl ||
                                                                photoInfo.meta.thumbnailUrl ||
                                                                photoInfo.meta.viewUrl
                                                              }
                                                              alt="Ürün fotoğrafı"
                                                              style={{
                                                                width: '100%',
                                                                height: '100%',
                                                                objectFit: 'cover',
                                                              }}
                                                            />
                                                          </div>
                                                          <div className="d-flex flex-column align-items-center gap-1 mt-1">
                                                            <label className="btn btn-link btn-sm p-0">
                                                              <i className="fas fa-sync-alt me-1"></i>
                                                              Değiştir
                                                              <input
                                                                type="file"
                                                                accept="image/*"
                                                                className="d-none"
                                                                disabled={uploadState.loading}
                                                                onChange={(e) => {
                                                                  const file =
                                                                    e.target.files && e.target.files[0];
                                                                  e.target.value = '';
                                                                  if (file) {
                                                                    handlePhotoFileChange(item.stockId, file);
                                                                  }
                                                                }}
                                                              />
                                                            </label>
                                                            <button
                                                              type="button"
                                                              className="btn btn-link btn-sm text-danger p-0"
                                                              onClick={() => handleRemovePhoto(item.stockId)}
                                                            >
                                                              <i className="fas fa-trash-alt me-1"></i>
                                                              Kaldır
                                                            </button>
                                                          </div>
                                                        </>
                                                      ) : (
                                                        <>
                                                          <label className="btn btn-outline-secondary btn-sm mb-0">
                                                            <i className="fas fa-camera me-1"></i>
                                                            Ekle
                                                            <input
                                                              type="file"
                                                              accept="image/*"
                                                              className="d-none"
                                                              disabled={uploadState.loading}
                                                              onChange={(e) => {
                                                                const file =
                                                                  e.target.files && e.target.files[0];
                                                                e.target.value = '';
                                                                if (file) {
                                                                  handlePhotoFileChange(item.stockId, file);
                                                                }
                                                              }}
                                                            />
                                                          </label>
                                                          {uploadState.loading && (
                                                            <small className="text-muted d-block">
                                                              <span
                                                                className="spinner-border spinner-border-sm me-1"
                                                                role="status"
                                                              />
                                                              Yükleniyor...
                                                            </small>
                                                          )}
                                                          {uploadState.error && (
                                                            <small className="text-danger d-block">
                                                              {uploadState.error}
                                                            </small>
                                                          )}
                                                        </>
                                                      )}
                                                    </div>
                                                  </td>
                                                  <td className="text-center">
                                                    <button
                                                      type="button"
                                                      className="btn btn-link text-danger btn-sm"
                                                      onClick={() => handleRemoveItem(item.stockId)}
                                                      aria-label={`${item.productName} ürününü çıkar`}
                                                    >
                                                      <i className="fas fa-trash-alt"></i>
                                                    </button>
                                                  </td>
                                                </tr>
                                              );
                                            })}
                                          </tbody>
                                        </table>
                                      </div>
                                      <div className="d-flex justify-content-between flex-wrap gap-2 mt-2">
                                        <span className="badge bg-light text-dark">
                                          <i className="fas fa-layer-group me-1"></i>
                                          {transferItems.length} farklı ürün
                                        </span>
                                        <span className="badge bg-primary">
                                          <i className="fas fa-boxes me-1"></i>
                                          Toplam {totalTransferQuantity} adet
                                        </span>
                                      </div>
                                    </>
                                  )}
                                  {validationErrors.transferItems && (
                                    <div className="text-danger mt-2">
                                      <i className="fas fa-exclamation-circle me-1"></i>
                                      {validationErrors.transferItems}
                                    </div>
                                  )}
                                </div>
                              </>
                            )}
                          </div>
                        </div>
                      </div>

                      <div className="col-12 mt-3">
                        <div className="alert alert-info d-flex align-items-start">
                          <i className="fas fa-lightbulb fa-2x me-3 mt-1"></i>
                          <div>
                            <strong>İpucu:</strong>{' '}
                            {isCustomerTransfer ? (
                              <>
                                Müşteri sevkiyatlarında stok yalnızca kaynak depodan düşer ve teslimat
                                bilgileri kayıt altına alınır. Şoför ve müşteri iletişim bilgilerini doğru
                                girdiğinizden emin olun.
                              </>
                            ) : (
                              <>
                                Transfer işlemi, kaynak depodaki stoğu azaltıp hedef depodaki stoğu
                                artıracaktır. Stok, transfer yolda iken rezerve edilir.
                              </>
                            )}
                          </div>
                        </div>
                      </div>
                    </div>
                  </div>
                )}

                {/* Step 2: Driver & Vehicle Info */}
                {currentStep === 2 && (
                  <div style={{ animation: 'fadeIn 0.3s ease-in' }}>
                    <h5 className="mb-3 text-primary">
                      <i className="fas fa-truck me-2"></i>
                      Taşıma Bilgilerini Girin
                    </h5>

                    {/* Pick a known driver instead of retyping four fields every time. */}
                    <div className="card border-primary-subtle bg-light mb-3">
                      <div className="card-body py-3">
                        <label className="form-label fw-bold mb-2">
                          <i className="fas fa-address-book text-primary me-1"></i>
                          Kayıtlı şoförlerden seç
                          <span className="text-muted fw-normal ms-1">(isteğe bağlı)</span>
                        </label>
                        <DriverPicker onPick={applyDriver} />
                      </div>
                    </div>

                    <div className="row g-3">
                      <div className="col-md-6">
                        <label className="form-label fw-bold">
                          <i className="fas fa-user me-1"></i>
                          Şoför Adı Soyadı *
                        </label>
                        <input
                          type="text"
                          className={`form-control form-control-lg ${validationErrors.driverName ? 'is-invalid' : formData.driverName.trim().length >= 3 ? 'is-valid' : ''}`}
                          name="driverName"
                          value={formData.driverName}
                          onChange={handleChange}
                          required
                          placeholder="Örn: Ahmet Yılmaz"
                          minLength="3"
                          maxLength="100"
                        />
                        {validationErrors.driverName && (
                          <div className="invalid-feedback">{validationErrors.driverName}</div>
                        )}
                      </div>

                      <div className="col-md-6">
                        <label className="form-label fw-bold">
                          <i className="fas fa-id-card me-1"></i>
                          TC Kimlik Numarası *
                        </label>
                        <input
                          type="text"
                          className={`form-control form-control-lg ${validationErrors.driverTcId ? 'is-invalid' : /^[0-9]{11}$/.test(formData.driverTcId) ? 'is-valid' : ''}`}
                          name="driverTcId"
                          value={formData.driverTcId}
                          onChange={handleChange}
                          required
                          placeholder="00000000000"
                          pattern="[0-9]{11}"
                          maxLength="11"
                        />
                        {validationErrors.driverTcId && (
                          <div className="invalid-feedback">{validationErrors.driverTcId}</div>
                        )}
                        {!validationErrors.driverTcId && formData.driverTcId && (
                          <small className="text-muted">{formData.driverTcId.length}/11 rakam</small>
                        )}
                      </div>

                      <div className="col-md-6">
                        <label className="form-label fw-bold">
                          <i className="fas fa-phone me-1"></i>
                          Şoför Telefonu *
                        </label>
                        <div className="input-group input-group-lg phone-input-group">
                          <span className="input-group-text">+90</span>
                          <input
                            type="tel"
                            className={`form-control ${getPhoneValidationClass(formData.driverPhone, validationErrors.driverPhone)}`}
                            name="driverPhone"
                            value={formatPhoneInputValue(formData.driverPhone)}
                            onChange={(e) => handlePhoneInput('driverPhone', e.target.value)}
                            required
                            placeholder={PHONE_PLACEHOLDER}
                            maxLength="13"
                            inputMode="numeric"
                          />
                        </div>
                        {validationErrors.driverPhone && (
                          <div className="invalid-feedback">{validationErrors.driverPhone}</div>
                        )}
                      </div>

                      <div className="col-md-6">
                        <label className="form-label fw-bold">
                          <i className="fas fa-car me-1"></i>
                          Araç Plakası *
                        </label>
                        <VehiclePicker
                          value={formData.vehiclePlate}
                          driverId={selectedDriverId}
                          invalid={Boolean(validationErrors.vehiclePlate)}
                          onPick={applyVehicle}
                        />
                        {validationErrors.vehiclePlate ? (
                          <div className="text-danger small mt-1">{validationErrors.vehiclePlate}</div>
                        ) : (
                          <small className="text-muted">
                            Şoför seçiliyse ona atanmış araçlar üstte listelenir. Yeni plakayı yazıp listeden
                            ekleyebilirsiniz.
                          </small>
                        )}
                      </div>

                      <div className="col-md-6">
                        <label className="form-label fw-bold">
                          <i className="fas fa-calendar-alt me-1"></i>
                          Transfer Tarihi
                        </label>
                        <input
                          type="datetime-local"
                          className="form-control form-control-lg"
                          name="transferDate"
                          value={formData.transferDate}
                          onChange={handleChange}
                          required
                        />
                      </div>

                      <div className="col-12">
                        <label className="form-label fw-bold">
                          <i className="fas fa-sticky-note me-1"></i>
                          Notlar (Opsiyonel)
                        </label>
                        <textarea
                          className="form-control"
                          name="notes"
                          value={formData.notes}
                          onChange={handleChange}
                          rows="3"
                          placeholder="Transfer ile ilgili ek bilgiler..."
                          maxLength="500"
                        ></textarea>
                        <small className="text-muted float-end">{formData.notes.length}/500</small>
                      </div>
                    </div>
                  </div>
                )}

                {/* Step 3: Summary & Confirm */}
                {currentStep === 3 && !submitSuccess && (
                  <div style={{ animation: 'fadeIn 0.3s ease-in' }}>
                    {loading ? (
                      <div className="py-4">
                        <div className="text-center mb-4">
                          <div
                            className="spinner-border text-primary mb-3"
                            style={{ width: '3.5rem', height: '3.5rem' }}
                            role="status"
                          >
                            <span className="visually-hidden">Yükleniyor...</span>
                          </div>
                          <h4 className="text-primary mb-2">
                            <i className="fas fa-cog fa-spin me-2"></i>
                            Transfer Oluşturuluyor...
                          </h4>
                          <p className="text-muted mb-3">
                            Transfer kaydı sisteme ekleniyor, lütfen bekleyin.
                          </p>
                          <div className="progress mx-auto" style={{ maxWidth: '500px', height: '8px' }}>
                            <div
                              className="progress-bar progress-bar-striped progress-bar-animated bg-primary"
                              role="progressbar"
                              style={{ width: '100%' }}
                            ></div>
                          </div>
                        </div>

                        {/* Show summary while loading */}
                        <div className="row g-2 mt-3">
                          <div className="col-md-4">
                            <div className="card border-danger h-100">
                              <div className="card-body text-center py-3">
                                <i className="fas fa-warehouse text-danger fa-2x mb-2"></i>
                                <div className="small text-muted">Kaynak</div>
                                <div className="fw-bold">{sourceWarehouse?.name}</div>
                              </div>
                            </div>
                          </div>
                          <div className="col-md-4">
                            <div className="card border-success h-100">
                              <div className="card-body text-center py-3">
                                <i className="fas fa-warehouse text-success fa-2x mb-2"></i>
                                <div className="small text-muted">Hedef</div>
                                <div className="fw-bold">{destinationWarehouse?.name}</div>
                              </div>
                            </div>
                          </div>
                          <div className="col-md-4">
                            <div className="card border-primary h-100">
                              <div className="card-body text-center py-3">
                                <i className="fas fa-boxes text-primary fa-2x mb-2"></i>
                                <div className="small text-muted">Miktar</div>
                                <div className="fw-bold fs-5">{totalTransferQuantity} Adet</div>
                              </div>
                            </div>
                          </div>
                        </div>
                      </div>
                    ) : (
                      <>
                        <div className="alert alert-primary d-flex align-items-center mb-4">
                          <div className="flex-shrink-0">
                            <i className="fas fa-info-circle fa-2x me-3"></i>
                          </div>
                          <div>
                            <h5 className="alert-heading mb-1">
                              <i className="fas fa-clipboard-check me-2"></i>
                              Transfer Özeti
                            </h5>
                            <p className="mb-0">
                              Lütfen transfer bilgilerini dikkatlice kontrol edin. Onayladığınızda transfer
                              işlemi başlatılacaktır.
                            </p>
                          </div>
                        </div>

                        <div className="row g-3">
                          <div className="col-md-6">
                            <div className="card h-100 border-danger">
                              <div className="card-header bg-danger text-white">
                                <i className="fas fa-warehouse me-2"></i>
                                Kaynak Depo
                              </div>
                              <div className="card-body">
                                <h6 className="fw-bold">{sourceWarehouse?.name}</h6>
                                <p className="mb-0 text-muted small">
                                  <i className="fas fa-map-marker-alt me-1"></i>
                                  {sourceWarehouse?.location}
                                </p>
                              </div>
                            </div>
                          </div>

                          <div className="col-md-6">
                            <div className={`card h-100 border-${isCustomerTransfer ? 'info' : 'success'}`}>
                              <div
                                className={`card-header text-white bg-${isCustomerTransfer ? 'info' : 'success'}`}
                              >
                                <i
                                  className={`fas ${isCustomerTransfer ? 'fa-user-tag' : 'fa-warehouse'} me-2`}
                                ></i>
                                {isCustomerTransfer ? 'Müşteri Bilgileri' : 'Hedef Depo'}
                              </div>
                              <div className="card-body">
                                {isCustomerTransfer ? (
                                  <>
                                    <h6 className="fw-bold">{formData.customerFullName}</h6>
                                    <p className="mb-1 text-muted small">
                                      <i className="fas fa-phone me-1"></i>
                                      {formattedCustomerPhone || '-'}
                                    </p>
                                    <p className="mb-0 text-muted small">
                                      <i className="fas fa-map-marker-alt me-1"></i>
                                      {formData.customerAddress}
                                    </p>
                                  </>
                                ) : (
                                  <>
                                    <h6 className="fw-bold">{destinationWarehouse?.name}</h6>
                                    <p className="mb-0 text-muted small">
                                      <i className="fas fa-map-marker-alt me-1"></i>
                                      {destinationWarehouse?.location}
                                    </p>
                                  </>
                                )}
                              </div>
                            </div>
                          </div>

                          <div className="col-12">
                            <div className="card border-primary">
                              <div className="card-header bg-primary text-white">
                                <i className="fas fa-box me-2"></i>
                                Ürün Detayları
                              </div>
                              <div className="card-body">
                                {transferItems.length === 0 ? (
                                  <div className="text-muted">
                                    <i className="fas fa-box-open me-2"></i>
                                    Ürün seçimi yapılmadı.
                                  </div>
                                ) : (
                                  <div className="table-responsive">
                                    <table className="table table-sm align-middle mb-0">
                                      <thead className="table-light">
                                        <tr>
                                          <th>Ürün</th>
                                          <th>SKU</th>
                                          <th className="text-center">Miktar</th>
                                        </tr>
                                      </thead>
                                      <tbody>
                                        {transferItems.map((item) => (
                                          <tr key={item.stockId || item.productId}>
                                            <td>{item.productName}</td>
                                            <td>
                                              <span className="badge bg-light text-dark">{item.sku}</span>
                                            </td>
                                            <td className="text-center">
                                              <span className="badge bg-primary">{item.quantity}</span>
                                            </td>
                                          </tr>
                                        ))}
                                      </tbody>
                                    </table>
                                    <div className="text-end mt-2">
                                      <strong>Toplam: {totalTransferQuantity} adet</strong>
                                    </div>
                                  </div>
                                )}
                              </div>
                            </div>
                          </div>

                          <div className="col-12">
                            <div className="card border-info">
                              <div className="card-header bg-info text-white">
                                <i className="fas fa-truck me-2"></i>
                                Taşıma Bilgileri
                              </div>
                              <div className="card-body">
                                <div className="row">
                                  <div className="col-md-6 mb-2">
                                    <i className="fas fa-user me-2 text-muted"></i>
                                    <strong>Şoför:</strong> {formData.driverName}
                                  </div>
                                  <div className="col-md-6 mb-2">
                                    <i className="fas fa-id-card me-2 text-muted"></i>
                                    <strong>TC:</strong> {formData.driverTcId}
                                  </div>
                                  <div className="col-md-6 mb-2">
                                    <i className="fas fa-phone me-2 text-muted"></i>
                                    <strong>Telefon:</strong> {formattedDriverPhone || '-'}
                                  </div>
                                  <div className="col-md-6 mb-2">
                                    <i className="fas fa-car me-2 text-muted"></i>
                                    <strong>Plaka:</strong> {formData.vehiclePlate.toUpperCase()}
                                  </div>
                                  {formData.notes && (
                                    <div className="col-12 mt-2">
                                      <i className="fas fa-sticky-note me-2 text-muted"></i>
                                      <strong>Notlar:</strong>
                                      <p className="mb-0 text-muted">{formData.notes}</p>
                                    </div>
                                  )}
                                </div>
                              </div>
                            </div>
                          </div>

                          <div className="col-12">
                            <div className="alert alert-warning">
                              <i className="fas fa-exclamation-triangle me-2"></i>
                              <strong>Dikkat:</strong> Transfer onaylandığında, kaynak depodaki stok rezerve
                              edilecektir.
                            </div>
                          </div>
                        </div>
                      </>
                    )}
                  </div>
                )}

                {/* Step 4: Success */}
                {currentStep === 4 && submitSuccess && (
                  <div style={{ animation: 'fadeIn 0.3s ease-in' }} className="text-center py-5">
                    <div className="mb-4">
                      <div
                        className="mx-auto rounded-circle bg-success bg-opacity-10 d-inline-flex align-items-center justify-content-center"
                        style={{ width: '120px', height: '120px' }}
                      >
                        <i className="fas fa-check-circle text-success" style={{ fontSize: '4rem' }}></i>
                      </div>
                    </div>

                    <h3 className="text-success mb-3">
                      <i className="fas fa-check-double me-2"></i>
                      {submitSuccess?.isApprovalRequest
                        ? 'Transfer Talebi Başarıyla Oluşturuldu!'
                        : 'Transfer Başarıyla Oluşturuldu!'}
                    </h3>

                    <p className="text-muted mb-4">
                      {submitSuccess?.isApprovalRequest ? (
                        <>
                          Transfer talebi <strong>#{createdTransferId}</strong> numarası ile sisteme başarıyla
                          kaydedildi.
                          <br />
                          <strong className="text-warning">Yönetici onayı bekleniyor.</strong>
                        </>
                      ) : (
                        <>
                          Transfer kaydı <strong>#{createdTransferId}</strong> numarası ile sisteme başarıyla
                          kaydedildi.
                        </>
                      )}
                    </p>

                    <div className="row g-3 mb-4">
                      <div className="col-md-4">
                        <div className="card border-primary">
                          <div className="card-body">
                            <div className="d-flex align-items-center">
                              <div className="bg-primary bg-opacity-10 rounded-circle p-3 me-3">
                                <i className="fas fa-warehouse text-primary fa-lg"></i>
                              </div>
                              <div className="text-start">
                                <small className="text-muted d-block">Kaynak</small>
                                <strong className="text-truncate d-block">{sourceWarehouse?.name}</strong>
                              </div>
                            </div>
                          </div>
                        </div>
                      </div>
                      <div className="col-md-4">
                        <div className="card border-success">
                          <div className="card-body">
                            <div className="d-flex align-items-center">
                              <div className="bg-success bg-opacity-10 rounded-circle p-3 me-3">
                                <i
                                  className={`fas ${isCustomerTransfer ? 'fa-user-tag' : 'fa-warehouse'} text-success fa-lg`}
                                ></i>
                              </div>
                              <div className="text-start">
                                <small className="text-muted d-block">
                                  {isCustomerTransfer ? 'Müşteri' : 'Hedef'}
                                </small>
                                <strong className="text-truncate d-block">
                                  {isCustomerTransfer
                                    ? formData.customerFullName
                                    : destinationWarehouse?.name}
                                </strong>
                                {isCustomerTransfer && (
                                  <small className="text-muted d-block text-truncate">
                                    {formattedCustomerPhone}
                                  </small>
                                )}
                              </div>
                            </div>
                          </div>
                        </div>
                      </div>
                      <div className="col-md-4">
                        <div className="card border-info">
                          <div className="card-body">
                            <div className="d-flex align-items-center">
                              <div className="bg-info bg-opacity-10 rounded-circle p-3 me-3">
                                <i className="fas fa-boxes text-info fa-lg"></i>
                              </div>
                              <div className="text-start">
                                <small className="text-muted d-block">Miktar</small>
                                <strong className="fs-5">{totalTransferQuantity} Adet</strong>
                              </div>
                            </div>
                          </div>
                        </div>
                      </div>
                    </div>

                    <div
                      className={`alert ${submitSuccess?.isApprovalRequest ? 'alert-warning' : 'alert-info'} d-flex align-items-start`}
                    >
                      <i
                        className={`fas ${submitSuccess?.isApprovalRequest ? 'fa-clock' : 'fa-info-circle'} fa-2x me-3 mt-1`}
                      ></i>
                      <div className="text-start">
                        <strong>
                          {submitSuccess?.isApprovalRequest ? 'Onay Bekleniyor:' : 'Sonraki Adımlar:'}
                        </strong>
                        <ul className="mb-0 mt-2 text-start">
                          {submitSuccess?.isApprovalRequest ? (
                            <>
                              <li>Transfer talebiniz yönetici onayına gönderildi</li>
                              <li>Onay durumunu "Taleplerim" bölümünden takip edebilirsiniz</li>
                              <li>Yönetici onayladıktan sonra transfer başlayacak</li>
                              <li>
                                Şoför: <strong>{formData.driverName}</strong>
                              </li>
                              <li>
                                Araç plakası: <strong>{formData.vehiclePlate}</strong>
                              </li>
                            </>
                          ) : (
                            <>
                              <li>Transfer "Transfer Geçmişi" bölümünden takip edilebilir</li>
                              <li>
                                Şoför <strong>{formData.driverName}</strong> transferi teslim alabilir
                              </li>
                              <li>
                                Araç plakası: <strong>{formData.vehiclePlate}</strong>
                              </li>
                              <li>
                                Transfer durumunu güncellemek için "Yola Çıkar" veya "Tamamla" butonlarını
                                kullanabilirsiniz
                              </li>
                              {isCustomerTransfer && (
                                <li>
                                  Müşteri: <strong>{formData.customerFullName}</strong> (
                                  {formattedCustomerPhone || '-'})
                                </li>
                              )}
                            </>
                          )}
                        </ul>
                      </div>
                    </div>
                  </div>
                )}
              </div>

              <div className="modal-footer bg-light">
                {submitSuccess ? (
                  // Success step buttons
                  <button type="button" className="btn btn-success px-5" onClick={handleClose}>
                    <i className="fas fa-check me-2"></i>
                    Tamam, Kapat
                  </button>
                ) : (
                  // Normal flow buttons
                  <>
                    {currentStep > 1 && (
                      <button
                        type="button"
                        className="btn btn-outline-secondary"
                        onClick={handlePrevious}
                        disabled={loading}
                      >
                        <i className="fas fa-arrow-left me-2"></i>
                        Geri
                      </button>
                    )}

                    <button type="button" className="btn btn-secondary" onClick={onClose} disabled={loading}>
                      <i className="fas fa-times me-2"></i>
                      İptal
                    </button>

                    {currentStep < 3 ? (
                      <button
                        type="button"
                        className="btn btn-primary px-4"
                        onClick={handleNext}
                        disabled={loadingData}
                      >
                        İleri
                        <i className="fas fa-arrow-right ms-2"></i>
                      </button>
                    ) : (
                      <button
                        type="submit"
                        className="btn btn-success btn-lg px-5"
                        disabled={
                          loading ||
                          activityChecking ||
                          loadingData ||
                          orderAllowance.retrying ||
                          totalTransferQuantity === 0
                        }
                      >
                        {activityChecking ? (
                          <>
                            <span
                              className="spinner-border spinner-border-sm me-2"
                              role="status"
                              aria-hidden="true"
                            ></span>
                            Müşteri geçmişi kontrol ediliyor...
                          </>
                        ) : loading ? (
                          <>
                            <span
                              className="spinner-border spinner-border-sm me-2"
                              role="status"
                              aria-hidden="true"
                            ></span>
                            Lütfen Bekleyin...
                          </>
                        ) : (
                          <>
                            <i className="fas fa-check-double me-2"></i>
                            Transferi Onayla ve Oluştur
                          </>
                        )}
                      </button>
                    )}
                  </>
                )}
              </div>
            </form>
          </div>
        </div>
      </div>
    </>
  );
};

export default StockTransferModal;
