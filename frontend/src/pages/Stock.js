import React, { useState, useEffect, useMemo, useCallback, useRef } from 'react';
import { useLocation } from 'react-router-dom';
import axios from 'axios';
import useSecurityCodePrompt from '../components/useSecurityCodePrompt';
import { compressImage } from '../utils/image';
import { formatPhoneForDisplay } from '../utils/phone';
import StockForm from '../components/StockForm';
import { formatIsoDateTr } from '../utils/date';
import QuickStockAdjustModal from '../components/QuickStockAdjustModal';
import StockRemoveSearchModal from '../components/StockRemoveSearchModal';
import StockSettingsModal from '../components/StockSettingsModal';
import StockTransferModal from '../components/StockTransferModal';
import ServiceHandoverModal from '../components/ServiceHandoverModal';
import StockReservationBreakdown from '../components/StockReservationBreakdown';
import StockShortagePanel from '../components/StockShortagePanel';
import DeliveryReceiptPanel from '../components/DeliveryReceiptPanel';
import TransferReturnPanel from '../components/TransferReturnPanel';
import CustomerLinkPicker from '../components/CustomerLinkPicker';
import StockRequestApprovalModal from '../components/StockRequestApprovalModal';
import SearchableSelect from '../components/SearchableSelect';
import MultiSearchableSelect from '../components/MultiSearchableSelect';
import FilterChips from '../components/FilterChips';
import ConfirmModal from '../components/ConfirmModal';
import NotesModal from '../components/NotesModal';
import AuditTimelineModal from '../components/AuditTimelineModal';
import MyStockRequestsModal from '../components/MyStockRequestsModal';
import PaginationControls from '../components/PaginationControls';
import useStockShortages from '../hooks/useStockShortages';

// Helper function to format dates in Turkey timezone
const formatDateInTurkeyTimezone = (isoDateString, options = {}) => {
  if (!isoDateString) return '-';
  try {
    const date = new Date(isoDateString);
    // Force Turkey timezone display
    return date.toLocaleString('tr-TR', {
      timeZone: 'Europe/Istanbul',
      ...options,
    });
  } catch (error) {
    console.error('Date formatting error:', error);
    return '-';
  }
};

const getTotalElementsFromResponse = (data) => {
  if (!data) return 0;
  if (typeof data.totalElements === 'number') return data.totalElements;
  if (Array.isArray(data.content)) return data.content.length;
  if (Array.isArray(data)) return data.length;
  return 0;
};

const PAGE_SIZE_OPTIONS = [20, 50, 100, 250];

// Stable filters bar component to prevent input remount/focus loss
const StockFiltersBar = ({
  searchTerm,
  setSearchTerm,
  selectedWarehouseIds,
  setSelectedWarehouseIds,
  selectedWarehouseById,
  setSelectedWarehouseById,
  brandId,
  setBrandId,
  brandOpt,
  setBrandOpt,
  colorId,
  setColorId,
  colorOpt,
  setColorOpt,
  categories,
  subcategories,
  setSubcategories,
  selectedCategory,
  setSelectedCategory,
  selectedSubcategory,
  setSelectedSubcategory,
  showReserved,
  setShowReserved,
  showConsigned,
  setShowConsigned,
  hideOutOfStock,
  setHideOutOfStock,
  stockLastUpdatedFrom,
  setStockLastUpdatedFrom,
  stockLastUpdatedTo,
  setStockLastUpdatedTo,
  stockLastUpdatedFromTime,
  setStockLastUpdatedFromTime,
  stockLastUpdatedToTime,
  setStockLastUpdatedToTime,
  stockIrsaliyeNo,
  setStockIrsaliyeNo,
  stockIrsaliyeDateFrom,
  setStockIrsaliyeDateFrom,
  stockIrsaliyeDateTo,
  setStockIrsaliyeDateTo,
  getWarehouseById,
}) => {
  const searchInputRef = useRef(null);

  useEffect(() => {
    if (searchInputRef.current && document.activeElement !== searchInputRef.current) {
      searchInputRef.current.focus();
      const len = searchInputRef.current.value.length;
      try {
        searchInputRef.current.setSelectionRange(len, len);
      } catch {}
    }
  }, [searchTerm]);

  return (
    <>
      <style>{`
        /* Stock highlight animation */
        @keyframes highlightPulse {
          0%, 100% { 
            background-color: rgba(59, 130, 246, 0.15);
            box-shadow: 0 0 0 0 rgba(59, 130, 246, 0.4);
          }
          50% { 
            background-color: rgba(59, 130, 246, 0.25);
            box-shadow: 0 0 0 10px rgba(59, 130, 246, 0);
          }
        }
        
        .stock-highlighted {
          animation: highlightPulse 2s ease-in-out infinite;
          transition: all 0.3s ease;
        }
        
        @media (max-width: 1155px) {
          .stock-mobile-card,
          .transfer-mobile-card {
            border-radius: 22px;
            border: 1px solid rgba(15,23,42,0.12);
            background: linear-gradient(135deg, #ffffff, #f8fafc);
            box-shadow: 0 16px 40px rgba(15,23,42,0.12);
          }
          .stock-mobile-card.is-selected,
          .transfer-mobile-card.is-selected {
            border-color: #3b82f6 !important;
            box-shadow: 0 20px 45px rgba(59,130,246,0.22);
          }
          .stock-mobile-card.stock-highlighted {
            border-color: #3b82f6 !important;
          }
          .stock-mobile-card__header,
          .transfer-mobile-card__header {
            display: flex;
            flex-direction: column;
            gap: 0.75rem;
            padding-bottom: 0.75rem;
            border-bottom: 1px solid rgba(15,23,42,0.08);
            margin-bottom: 1rem;
          }
          .stock-mobile-card__warehouse {
            font-size: 0.8rem;
            text-transform: uppercase;
            letter-spacing: 0.08em;
            color: #94a3b8;
          }
          .stock-mobile-card__title,
          .transfer-mobile-card__title {
            font-size: 1.05rem;
            font-weight: 600;
            color: #0f172a;
            margin-bottom: 0.1rem;
          }
          .transfer-mobile-card__header .text-muted.small {
            display: block;
          }
          .transfer-mobile-card__badges {
            text-align: right;
            margin-top: 0.5rem;
          }
          .transfer-mobile-card__badges small {
            color: #64748b;
            font-size: 0.75rem;
            display: block;
            margin-bottom: 0.5rem;
          }
          .transfer-mobile-card__badges .d-flex {
            gap: 0.5rem !important;
            justify-content: flex-end;
            flex-wrap: wrap;
            align-items: center;
          }
        .mobile-selection-toolbar {
          border: 1px solid rgba(15, 23, 42, 0.08);
          border-radius: 18px;
          padding: 0.75rem 1rem;
          background: #fff;
          box-shadow: 0 10px 25px rgba(15, 23, 42, 0.08);
        }
        .mobile-selection-toolbar .btn {
          min-width: 110px;
          }
          .mobile-chip {
            border-radius: 999px;
            padding: 0.4rem 0.85rem;
            font-size: 0.7rem;
            font-weight: 600;
            border: none;
            display: inline-flex;
            align-items: center;
            white-space: nowrap;
            box-shadow: 0 2px 4px rgba(0,0,0,0.08);
          }
          .mobile-chip.badge {
            border: none;
          }
          .mobile-chip.bg-warning {
            background: linear-gradient(135deg, #fbbf24 0%, #f59e0b 100%) !important;
            color: #fff !important;
          }
          .mobile-chip.bg-info {
            background: linear-gradient(135deg, #3b82f6 0%, #2563eb 100%) !important;
            color: #fff !important;
          }
          .mobile-chip.bg-success {
            background: linear-gradient(135deg, #10b981 0%, #059669 100%) !important;
            color: #fff !important;
          }
          .mobile-chip.bg-danger {
            background: linear-gradient(135deg, #ef4444 0%, #dc2626 100%) !important;
            color: #fff !important;
          }
          .mobile-card-checkbox-wrapper {
            width: 36px;
            height: 36px;
            border-radius: 12px;
            background: rgba(15,23,42,0.04);
            display: inline-flex;
            align-items: center;
            justify-content: center;
          }
          .mobile-card-checkbox {
            appearance: none;
            width: 18px;
            height: 18px;
            border-radius: 6px;
            border: 2px solid rgba(15,23,42,0.35);
            background: #fff;
            position: relative;
            cursor: pointer;
            transition: all 0.2s ease;
          }
          .mobile-card-checkbox:checked {
            background: linear-gradient(135deg, #2563eb 0%, #7c3aed 100%);
            border-color: transparent;
            box-shadow: 0 4px 10px rgba(37,99,235,0.35);
          }
          .mobile-card-checkbox:checked::after {
            content: '';
            position: absolute;
            left: 4px;
            top: 1px;
            width: 6px;
            height: 10px;
            border: solid #fff;
            border-width: 0 2px 2px 0;
            transform: rotate(45deg);
          }
          .mobile-card-checkbox:focus-visible {
            outline: none;
            box-shadow: 0 0 0 4px rgba(59,130,246,0.35);
          }
          .stock-mobile-card__tags {
            display: flex;
            justify-content: space-between;
            gap: 0.75rem;
            align-items: center;
            flex-wrap: wrap;
            margin-bottom: 1rem;
          }
          .stock-mobile-card__tags-left {
            display: inline-flex;
            flex-wrap: wrap;
            gap: 0.4rem;
            align-items: center;
          }
          .stock-mobile-card__tags-right {
            margin-left: auto;
            display: flex;
            justify-content: flex-end;
            min-height: 36px;
          }
          .mobile-chip-note {
            background: rgba(15,23,42,0.06);
            color: #475569;
            width: 100%;
            min-height: 2.5rem;
            max-height: 120px;
            overflow-y: auto;
            overflow-x: hidden;
            display: flex;
            align-items: center;
            justify-content: center;
            flex-wrap: wrap;
            word-wrap: break-word;
            white-space: normal;
            padding: 0.75rem 1rem;
            border-radius: 16px;
            line-height: 1.5;
            font-size: 0.875rem;
            text-align: center;
            box-sizing: border-box;
          }
          .mobile-chip-note i {
            flex-shrink: 0;
            margin-right: 0.5rem;
          }
        .mobile-stat-grid {
          row-gap: 0.75rem;
          align-items: stretch;
          text-align: center;
        }
        .mobile-stat-grid .mobile-stat-tile {
          border-radius: 16px;
          padding: 0.9rem;
          border: 1px solid rgba(15,23,42,0.08);
          background: #fff;
          text-align: center;
          display: flex;
          flex-direction: column;
          justify-content: center;
          align-items: center;
          gap: 0.35rem;
          min-height: 96px;
        }
        .mobile-stat-grid .col-6,
        .mobile-stat-grid .col-4 {
          display: flex;
          align-items: stretch;
          text-align: center;
        }
          .mobile-stat-grid .col-6 .mobile-stat-tile,
          .mobile-stat-grid .col-4 .mobile-stat-tile {
            width: 100%;
            height: 100%;
          }
        .mobile-stat-tile .label {
          font-size: 0.7rem;
          text-transform: uppercase;
          letter-spacing: 0.08em;
          color: #94a3b8;
          white-space: nowrap;
          display: inline-flex;
          align-items: center;
          justify-content: center;
          gap: 0.3rem;
        }
        .mobile-stat-tile .label i {
          font-size: 0.85rem;
        }
        .mobile-stat-tile .value {
          font-size: 1.15rem;
          font-weight: 600;
          color: #0f172a;
          display: flex;
          align-items: center;
          justify-content: center;
          width: 100%;
        }
          .stock-mobile-card__footer,
          .transfer-mobile-card__footer {
            display: flex;
            flex-direction: column;
            align-items: center;
            gap: 0.75rem;
          }
          .stock-mobile-card__actions,
          .transfer-mobile-card__actions {
            display: flex;
            flex-wrap: wrap;
            gap: 0.6rem;
            justify-content: center;
            align-items: center;
            width: 100%;
            margin-top: 0.5rem;
            padding-top: 0.75rem;
            border-top: 1px solid rgba(15,23,42,0.08);
          }
          .mobile-action-btn {
            width: 44px;
            height: 44px;
            border-radius: 12px !important;
            display: inline-flex;
            align-items: center;
            justify-content: center;
            padding: 0 !important;
            box-shadow: 0 2px 6px rgba(0,0,0,0.1);
            transition: all 0.2s ease;
          }
          .mobile-action-btn:hover {
            transform: translateY(-2px);
            box-shadow: 0 4px 8px rgba(0,0,0,0.15);
          }
          .mobile-action-btn i {
            font-size: 0.95rem;
          }
          .transfer-mobile-card__primary-actions {
            display: flex;
            flex-direction: column;
            gap: 0.5rem;
            margin-bottom: 0.75rem;
            align-items: center;
          }
          .transfer-mobile-card__primary-actions .btn {
            border-radius: 14px;
            font-weight: 600;
            width: 100%;
            max-width: 100%;
          }
          .transfer-mobile-card__summary {
            border-radius: 16px;
            border: 1px solid rgba(15,23,42,0.08);
            background: #fff;
            padding: 0.9rem;
            margin-top: 1rem;
          }
          .transfer-type-pill {
            border-radius: 999px;
            padding: 0.4rem 0.85rem;
            font-size: 0.7rem;
            font-weight: 600;
            background: linear-gradient(135deg, #f1f5f9 0%, #e2e8f0 100%);
            color: #475569;
            border: 1px solid rgba(148,163,184,0.3);
            display: inline-flex;
            align-items: center;
            white-space: nowrap;
            box-shadow: 0 2px 4px rgba(0,0,0,0.06);
          }
        }

        .stock-filter-card {
          border: 1px solid rgba(15,23,42,0.08);
          border-radius: 18px;
          padding: 0.85rem 1rem;
          background: #fff;
          height: 100%;
          box-shadow: 0 10px 25px rgba(15, 23, 42, 0.05);
        }
        .stock-filter-card small {
          text-transform: uppercase;
          font-size: 0.7rem;
          color: #94a3b8;
          letter-spacing: 0.08em;
        }
        .stock-filter-card select,
        .stock-filter-card .input-group,
        .stock-filter-card .form-select {
          margin-top: 0.4rem;
        }
        .stock-filter-toggle-modern {
          display: flex;
          flex-wrap: wrap;
          gap: 0.5rem;
        }
        .stock-filter-toggle-modern .btn {
          border-radius: 999px;
          padding: 0.35rem 0.9rem;
        }

        .approval-mobile-list {
          border-radius: 18px;
          border: 1px solid rgba(15,23,42,0.08);
          background: #fff;
          max-height: 60vh;
          overflow-y: auto;
        }
        .approval-mobile-card {
          border-bottom: 1px solid rgba(15,23,42,0.07);
          padding: 0.85rem 1rem;
        }
        .approval-mobile-card:last-child {
          border-bottom: none;
        }
        .approval-pill {
          border-radius: 999px;
          padding: 0.3rem 0.75rem;
          font-size: 0.72rem;
          font-weight: 600;
          background: #f1f5f9;
          color: #0f172a;
        }
      `}</style>
      <div className="row g-3 align-items-stretch mb-3">
        <div className="col-12 col-md-6 col-xl-3">
          <div className="stock-filter-card">
            <small>Arama</small>
            <div className="input-group mt-2">
              <span className="input-group-text bg-transparent border-end-0">
                <i className="fas fa-search text-secondary"></i>
              </span>
              <input
                ref={searchInputRef}
                type="text"
                className="form-control border-start-0"
                placeholder="Ürün adı, stok kodu, depo, müşteri, telefon veya irsaliye no ara..."
                value={searchTerm}
                onChange={(e) => setSearchTerm(e.target.value)}
              />
            </div>
          </div>
        </div>
        <div className="col-12 col-md-6 col-xl-3">
          <div className="stock-filter-card">
            <small>Depo</small>
            <div className="mt-2">
              <MultiSearchableSelect
                label=""
                values={selectedWarehouseIds}
                onChange={(nextIds, nextById) => {
                  setSelectedWarehouseIds(Array.isArray(nextIds) ? nextIds : []);
                  setSelectedWarehouseById(nextById || {});
                }}
                searchEndpoint="/api/warehouses"
                placeholder={
                  selectedWarehouseIds?.length ? `Seçili depo: ${selectedWarehouseIds.length}` : 'Depo ara...'
                }
                renderOption={(w) => w.name}
                getOptionLabel={(w) => w?.name || (w?.id != null ? String(w.id) : '')}
              />
            </div>
          </div>
        </div>
        <div className="col-12 col-md-6 col-xl-3">
          <div className="stock-filter-card">
            <small>Marka</small>
            <div className="mt-2">
              <SearchableSelect
                label=""
                value={brandId}
                onChange={(id, opt) => {
                  const parsed = id != null ? Number(id) : null;
                  setBrandId(Number.isNaN(parsed) ? null : parsed);
                  setBrandOpt(opt || null);
                }}
                searchEndpoint="/api/brands/search"
                placeholder="Marka ara..."
                allowClear={true}
                clearText="Temizle"
                wrapperClassName="mb-0"
              />
            </div>
          </div>
        </div>
        <div className="col-12 col-md-6 col-xl-3">
          <div className="stock-filter-card">
            <small>Renk</small>
            <div className="mt-2">
              <SearchableSelect
                label=""
                value={colorId}
                onChange={(id, opt) => {
                  const parsed = id != null ? Number(id) : null;
                  setColorId(Number.isNaN(parsed) ? null : parsed);
                  setColorOpt(opt || null);
                }}
                searchEndpoint="/api/colors/search"
                placeholder="Renk ara..."
                allowClear={true}
                clearText="Temizle"
                wrapperClassName="mb-0"
              />
            </div>
          </div>
        </div>
      </div>

      {/* Category filters */}
      <div className="row g-3 mb-3">
        <div className="col-12 col-md-6">
          <div className="stock-filter-card">
            <small>Ana Kategori</small>
            <select
              className="form-select mt-2"
              value={selectedCategory}
              onChange={(e) => setSelectedCategory(e.target.value)}
            >
              <option value="">Tüm Ana Kategoriler</option>
              {Array.isArray(categories) &&
                categories.map((category) => (
                  <option key={category.id} value={category.id}>
                    {category.name}
                  </option>
                ))}
            </select>
          </div>
        </div>
        <div className="col-12 col-md-6">
          <div className="stock-filter-card">
            <small>Alt Kategori</small>
            <select
              className="form-select mt-2"
              value={selectedSubcategory}
              onChange={(e) => setSelectedSubcategory(e.target.value)}
              disabled={!selectedCategory}
            >
              <option value="">{selectedCategory ? 'Tüm Alt Kategoriler' : 'Önce ana kategori seçin'}</option>
              {Array.isArray(subcategories) &&
                subcategories.map((subcategory) => (
                  <option key={subcategory.id} value={subcategory.id}>
                    {subcategory.name}
                  </option>
                ))}
            </select>
          </div>
        </div>
      </div>

      {/* Date Range Filters (date + optional time) */}
      <div className="row g-3 mb-3">
        <div className="col-12 col-md-6">
          <div className="stock-filter-card">
            <small>
              <i className="fas fa-calendar-alt me-1"></i>
              Son Güncelleme - Başlangıç
            </small>
            <div className="d-flex gap-2 mt-2 flex-wrap">
              <input
                type="date"
                className="form-control"
                value={stockLastUpdatedFrom}
                onChange={(e) => setStockLastUpdatedFrom(e.target.value)}
                style={{ fontSize: '0.9rem', flex: '1 1 140px' }}
              />
              <input
                type="time"
                className="form-control"
                value={stockLastUpdatedFromTime}
                onChange={(e) => setStockLastUpdatedFromTime(e.target.value)}
                placeholder="Saat (opsiyonel)"
                style={{ fontSize: '0.9rem', maxWidth: '120px' }}
                title="Saat (opsiyonel — boş bırakırsanız gün başı kullanılır)"
              />
            </div>
          </div>
        </div>
        <div className="col-12 col-md-6">
          <div className="stock-filter-card">
            <small>
              <i className="fas fa-calendar-check me-1"></i>
              Son Güncelleme - Bitiş
            </small>
            <div className="d-flex gap-2 mt-2 flex-wrap">
              <input
                type="date"
                className="form-control"
                value={stockLastUpdatedTo}
                onChange={(e) => setStockLastUpdatedTo(e.target.value)}
                min={stockLastUpdatedFrom || undefined}
                style={{ fontSize: '0.9rem', flex: '1 1 140px' }}
              />
              <input
                type="time"
                className="form-control"
                value={stockLastUpdatedToTime}
                onChange={(e) => setStockLastUpdatedToTime(e.target.value)}
                title="Saat (opsiyonel — boş bırakırsanız gün sonu kullanılır)"
                style={{ fontSize: '0.9rem', maxWidth: '120px' }}
              />
            </div>
          </div>
        </div>
      </div>

      {/*
        Waybill filters. Grouped into one card so it reads as "find the delivery" rather than as
        three unrelated boxes — the number alone answers "what came in on this irsaliye", and the
        date range answers "what came in that week" when nobody remembers the number.
      */}
      <div className="row g-3 mb-3">
        <div className="col-12">
          <div className="stock-filter-card">
            <small>
              <i className="fas fa-file-invoice me-1"></i>
              İrsaliye
            </small>
            <div className="row g-2 mt-2">
              <div className="col-12 col-lg-6">
                {/* The card's own rule adds a top margin to any .input-group; here the three
                    controls sit side by side and must line up, so it is neutralised. */}
                <div className="input-group" style={{ marginTop: 0 }}>
                  <span className="input-group-text bg-white">
                    <i className="fas fa-hashtag text-muted"></i>
                  </span>
                  <input
                    type="text"
                    className="form-control"
                    placeholder="İrsaliye no ile ara (kısmi arama)"
                    value={stockIrsaliyeNo}
                    onChange={(e) => setStockIrsaliyeNo(e.target.value)}
                    style={{ fontSize: '0.9rem' }}
                    maxLength="50"
                  />
                  {stockIrsaliyeNo && (
                    <button
                      type="button"
                      className="btn btn-outline-secondary"
                      onClick={() => setStockIrsaliyeNo('')}
                      title="İrsaliye no filtresini temizle"
                    >
                      <i className="fas fa-times"></i>
                    </button>
                  )}
                </div>
              </div>
              <div className="col-6 col-lg-3">
                <input
                  type="date"
                  className="form-control"
                  value={stockIrsaliyeDateFrom}
                  onChange={(e) => setStockIrsaliyeDateFrom(e.target.value)}
                  title="İrsaliye tarihi - başlangıç"
                  style={{ fontSize: '0.9rem' }}
                />
              </div>
              <div className="col-6 col-lg-3">
                <input
                  type="date"
                  className="form-control"
                  value={stockIrsaliyeDateTo}
                  onChange={(e) => setStockIrsaliyeDateTo(e.target.value)}
                  min={stockIrsaliyeDateFrom || undefined}
                  title="İrsaliye tarihi - bitiş"
                  style={{ fontSize: '0.9rem' }}
                />
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* Additional filters */}
      <div className="stock-filter-toggle-modern mb-3">
        <div>
          <input
            className="btn-check"
            type="checkbox"
            id="showReserved"
            checked={showReserved}
            onChange={(e) => setShowReserved(e.target.checked)}
          />
          <label
            className={`btn btn-sm btn-outline-secondary ${showReserved ? 'active' : ''}`}
            htmlFor="showReserved"
          >
            <i className="fas fa-lock me-1"></i>
            İleri Teslim Satış
          </label>
        </div>
        <div>
          <input
            className="btn-check"
            type="checkbox"
            id="showConsigned"
            checked={showConsigned}
            onChange={(e) => setShowConsigned(e.target.checked)}
          />
          <label
            className={`btn btn-sm btn-outline-secondary ${showConsigned ? 'active' : ''}`}
            htmlFor="showConsigned"
          >
            <i className="fas fa-handshake me-1"></i>
            Emanet
          </label>
        </div>
        <div>
          <input
            className="btn-check"
            type="checkbox"
            id="hideOutOfStock"
            checked={hideOutOfStock}
            onChange={(e) => setHideOutOfStock(e.target.checked)}
          />
          <label
            className={`btn btn-sm btn-outline-secondary ${hideOutOfStock ? 'active' : ''}`}
            htmlFor="hideOutOfStock"
          >
            <i className="fas fa-eye-slash me-1"></i>
            Stokta Olmayanları Gizle
          </label>
        </div>
        {(stockLastUpdatedFrom || stockLastUpdatedTo) && (
          <button
            className="btn btn-sm btn-outline-danger"
            onClick={() => {
              setStockLastUpdatedFrom('');
              setStockLastUpdatedTo('');
              setStockLastUpdatedFromTime('');
              setStockLastUpdatedToTime('');
            }}
            title="Tarih filtrelerini temizle"
          >
            <i className="fas fa-times me-1"></i>
            Tarih Filtrelerini Temizle
          </button>
        )}
      </div>

      <FilterChips
        className="mb-3"
        chips={[
          searchTerm
            ? { icon: 'fas fa-search', label: `Arama: "${searchTerm}"`, onClear: () => setSearchTerm('') }
            : null,
          ...(Array.isArray(selectedWarehouseIds) ? selectedWarehouseIds : [])
            .map((wid) => {
              const idNum = Number(wid);
              if (Number.isNaN(idNum)) return null;
              const name = selectedWarehouseById?.[idNum]?.name || getWarehouseById(idNum)?.name || idNum;
              return {
                icon: 'fas fa-warehouse',
                label: `Depo: ${name}`,
                onClear: () => {
                  setSelectedWarehouseIds((prev) =>
                    Array.isArray(prev) ? prev.filter((x) => Number(x) !== idNum) : []
                  );
                  setSelectedWarehouseById((prev) => {
                    const next = { ...(prev || {}) };
                    delete next[idNum];
                    return next;
                  });
                },
              };
            })
            .filter(Boolean),
          selectedCategory
            ? {
                icon: 'fas fa-tag',
                label: `Ana Kategori: ${Array.isArray(categories) ? categories.find((c) => c.id.toString() === selectedCategory)?.name || selectedCategory : selectedCategory}`,
                onClear: () => {
                  setSelectedCategory('');
                  setSelectedSubcategory('');
                  setSubcategories([]);
                },
              }
            : null,
          selectedSubcategory
            ? {
                icon: 'fas fa-tags',
                label: `Alt Kategori: ${subcategories.find((c) => c.id.toString() === selectedSubcategory)?.name || selectedSubcategory}`,
                onClear: () => setSelectedSubcategory(''),
              }
            : null,
          brandId
            ? {
                icon: 'fas fa-copyright',
                label: `Marka: ${brandOpt?.name || brandId}`,
                onClear: () => {
                  setBrandId(null);
                  setBrandOpt(null);
                },
              }
            : null,
          colorId
            ? {
                icon: 'fas fa-palette',
                label: `Renk: ${colorOpt?.name || colorId}`,
                onClear: () => {
                  setColorId(null);
                  setColorOpt(null);
                },
              }
            : null,
          showReserved
            ? { icon: 'fas fa-lock', label: 'İleri Teslim Satış', onClear: () => setShowReserved(false) }
            : null,
          showConsigned
            ? { icon: 'fas fa-handshake', label: 'Emanet Olanlar', onClear: () => setShowConsigned(false) }
            : null,
          hideOutOfStock
            ? {
                icon: 'fas fa-eye-slash',
                label: 'Stokta Olmayanlar Gizli',
                onClear: () => setHideOutOfStock(false),
              }
            : null,
          stockLastUpdatedFrom || stockLastUpdatedTo
            ? {
                icon: 'fas fa-calendar-alt',
                label: `Tarih: ${stockLastUpdatedFrom ? new Date(stockLastUpdatedFrom + 'T12:00:00').toLocaleDateString('tr-TR') : '...'} - ${stockLastUpdatedTo ? new Date(stockLastUpdatedTo + 'T12:00:00').toLocaleDateString('tr-TR') : '...'}${stockLastUpdatedFromTime || stockLastUpdatedToTime ? ' (saatli)' : ''}`,
                onClear: () => {
                  setStockLastUpdatedFrom('');
                  setStockLastUpdatedTo('');
                  setStockLastUpdatedFromTime('');
                  setStockLastUpdatedToTime('');
                },
              }
            : null,
          stockIrsaliyeNo
            ? {
                icon: 'fas fa-file-invoice',
                label: `İrsaliye No: "${stockIrsaliyeNo}"`,
                onClear: () => setStockIrsaliyeNo(''),
              }
            : null,
          stockIrsaliyeDateFrom || stockIrsaliyeDateTo
            ? {
                icon: 'fas fa-calendar-day',
                label: `İrsaliye Tarihi: ${formatIsoDateTr(stockIrsaliyeDateFrom) || '...'} - ${formatIsoDateTr(stockIrsaliyeDateTo) || '...'}`,
                onClear: () => {
                  setStockIrsaliyeDateFrom('');
                  setStockIrsaliyeDateTo('');
                },
              }
            : null,
        ].filter(Boolean)}
        onClearAll={() => {
          setSearchTerm('');
          setSelectedWarehouseIds([]);
          setSelectedWarehouseById({});
          setSelectedCategory('');
          setSelectedSubcategory('');
          setSubcategories([]);
          setBrandId(null);
          setColorId(null);
          setBrandOpt(null);
          setColorOpt(null);
          setShowReserved(false);
          setShowConsigned(false);
          setHideOutOfStock(false);
          setStockLastUpdatedFrom('');
          setStockLastUpdatedTo('');
          setStockLastUpdatedFromTime('');
          setStockLastUpdatedToTime('');
          setStockIrsaliyeNo('');
          setStockIrsaliyeDateFrom('');
          setStockIrsaliyeDateTo('');
        }}
      />
    </>
  );
};

const transferStatusMap = {
  PENDING: { label: 'Beklemede', bootstrap: 'warning', icon: 'clock' },
  PENDING_APPROVAL: { label: 'Beklemede', bootstrap: 'warning', icon: 'clock' },
  IN_TRANSIT: { label: 'Yolda', bootstrap: 'info', icon: 'truck' },
  COMPLETED: { label: 'Tamamlandı', bootstrap: 'success', icon: 'check-circle' },
  CANCELLED: { label: 'İptal Edildi', bootstrap: 'danger', icon: 'times-circle' },
  APPROVED: { label: 'Onaylandı', bootstrap: 'success', icon: 'check' },
  REJECTED: { label: 'Reddedildi', bootstrap: 'danger', icon: 'times' },
  DEFAULT: { label: 'İşlemde', bootstrap: 'secondary', icon: 'info-circle' },
};

const getTransferStatusMeta = (status) => {
  const key = (status || '').toUpperCase();
  return transferStatusMap[key] || transferStatusMap.DEFAULT;
};

/**
 * Planlı bir teslimatın listede nasıl görüneceği.
 *
 * Planlı sevkiyat kendi durumu olmayan bir hâl: kayıt IN_TRANSIT (mal rezerve) ama mal
 * hâlâ depoda duruyor. Durum rozetine "Yolda" yazmak listeye bakan kişiyi malı aramaya
 * gönderirdi; rozet bu yüzden tarihten türetiliyor.
 *
 * Gün farkı gün başlarından hesaplanıyor: bugün 09:00'da bakan biri için bu akşam
 * 18:00'deki teslimat "bugün", yarın 08:00'deki "yarın". Ham saat farkı ikisine de
 * "0 gün" derdi.
 */
const describeDeliveryPlan = (scheduledAt) => {
  if (!scheduledAt) return null;
  const startOfDay = (value) => {
    const date = new Date(value);
    date.setHours(0, 0, 0, 0);
    return date;
  };
  const days = Math.round((startOfDay(scheduledAt) - startOfDay(new Date())) / 86400000);
  if (days < 0) {
    return {
      days,
      label: 'Gecikmiş',
      badgeClass: 'danger',
      icon: 'triangle-exclamation',
      tone: 'danger',
    };
  }
  if (days === 0) {
    return { days, label: 'Bugün Teslim', badgeClass: 'danger', icon: 'truck-fast', tone: 'danger' };
  }
  if (days === 1) {
    return { days, label: 'Yarın Teslim', badgeClass: 'warning', icon: 'clock', tone: 'warning' };
  }
  return { days, label: 'Planlandı', badgeClass: 'warning', icon: 'calendar-day', tone: 'warning' };
};

const getTransferTypeLabel = (type) =>
  (type || 'WAREHOUSE') === 'CUSTOMER_DELIVERY' ? 'Müşteri Sevkiyatı' : 'Depo Transferi';

/** Rezerve sayısı; sıfır değilse kimin tuttuğunu açar. */
const ReservedCount = ({ stock, onShow, icon = true }) => {
  const reserved = stock.reservedQuantity || 0;
  const content = (
    <>
      {icon && <i className="fas fa-lock me-1" style={{ fontSize: '0.75rem' }} aria-hidden="true"></i>}
      {reserved}
    </>
  );
  if (reserved === 0) return <span className="text-muted">{content}</span>;
  return (
    <button
      type="button"
      className="btn btn-link p-0 fw-bold text-warning-emphasis"
      aria-label={`${stock.product?.name || 'Ürün'}: ${reserved} adet ileri teslim satış, kimin tuttuğunu göster`}
      onClick={() => onShow(stock)}
    >
      {content}
    </button>
  );
};

const Stock = () => {
  const wrapTextStyle = { whiteSpace: 'normal', wordBreak: 'break-word' };
  const location = useLocation();
  const role = (typeof window !== 'undefined' && localStorage.getItem('auth_role')) || 'ADMIN';
  const isAdmin = role === 'ADMIN';
  const canTransfer = isAdmin || role === 'STOCK_IN' || role === 'STOCK_OUT';
  const [stocks, setStocks] = useState([]);
  const [stockPage, setStockPage] = useState(0);
  const [stockPageSize, setStockPageSize] = useState(100);
  const [stockTotalPages, setStockTotalPages] = useState(0);
  const [totalStockCount, setTotalStockCount] = useState(0);
  const [stockStatusCounts, setStockStatusCounts] = useState({ all: 0, low: 0, out: 0 });
  const [totalQuantity, setTotalQuantity] = useState(0);
  const [products, setProducts] = useState([]);
  const [warehouses, setWarehouses] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [showForm, setShowForm] = useState(false);
  const [stockFormMode, setStockFormMode] = useState('create'); // create | request
  const [quickAdjustModal, setQuickAdjustModal] = useState({ show: false, stock: null, type: null });
  const [showStockRemoveSearch, setShowStockRemoveSearch] = useState(false);
  const [showSettingsModal, setShowSettingsModal] = useState(false);
  const [showTransferModal, setShowTransferModal] = useState(false);
  const [showHandoverModal, setShowHandoverModal] = useState(false);
  const [reservationStock, setReservationStock] = useState(null);
  const [showTransferHistory, setShowTransferHistory] = useState(false);
  const [transferDetailModal, setTransferDetailModal] = useState({ show: false, transfer: null });
  const [transferDetailPhotos, setTransferDetailPhotos] = useState({});
  // Görünen transferlerin makbuz durumu: transfer id -> makbuz özeti. Satır başına
  // istek atmak yerine sayfa başına tek istekle doldurulur.
  const [transferReceipts, setTransferReceipts] = useState({});
  // Detay panelinde makbuz değiştiğinde listedeki rozeti tazelemek için sayaç.
  const [transferReceiptsVersion, setTransferReceiptsVersion] = useState(0);
  const [bulkReceiptBusy, setBulkReceiptBusy] = useState(false);
  const [photoUpdateTimestamps, setPhotoUpdateTimestamps] = useState({});
  const [transferLightbox, setTransferLightbox] = useState({ show: false, images: [], index: 0 });
  const [selectedStock, setSelectedStock] = useState(null);
  const [transfers, setTransfers] = useState([]);
  const [transferPage, setTransferPage] = useState(0);
  const [transferPageSize, setTransferPageSize] = useState(100);
  const [transferTotalPages, setTransferTotalPages] = useState(0);
  const [transferTotalCount, setTransferTotalCount] = useState(0);
  const [transferStatusCounts, setTransferStatusCounts] = useState({});
  const [transferTypeCounts, setTransferTypeCounts] = useState({});
  const [filter, setFilter] = useState('all'); // all, low-stock, out-of-stock
  const [shortageView, setShortageView] = useState(null); // null: stok tablosu, 'supply' | 'negative'
  const shortages = useStockShortages();
  const reloadShortages = shortages.reload;
  const [brandId, setBrandId] = useState(null);
  const [colorId, setColorId] = useState(null);
  const [brandOpt, setBrandOpt] = useState(null);
  const [colorOpt, setColorOpt] = useState(null);
  const [selectedWarehouseIds, setSelectedWarehouseIds] = useState([]);
  const [selectedWarehouseById, setSelectedWarehouseById] = useState({});
  const [searchTerm, setSearchTerm] = useState('');
  const [showReserved, setShowReserved] = useState(false);
  const [showConsigned, setShowConsigned] = useState(false);
  const [hideOutOfStock, setHideOutOfStock] = useState(false);
  const [transferStatusFilter, setTransferStatusFilter] = useState('ALL');
  // Transfer filters
  const [transferProductName, setTransferProductName] = useState('');
  const [transferSku, setTransferSku] = useState('');
  const [transferDriver, setTransferDriver] = useState('');
  const [transferCustomer, setTransferCustomer] = useState('');
  const [transferNotes, setTransferNotes] = useState('');
  const [transferSourceWarehouseId, setTransferSourceWarehouseId] = useState(null);
  const [transferDestinationWarehouseId, setTransferDestinationWarehouseId] = useState(null);
  const [transferTypeFilter, setTransferTypeFilter] = useState('ALL');
  // Date filters for transfers (date required, time optional)
  const [transferDateFrom, setTransferDateFrom] = useState('');
  const [transferDateTo, setTransferDateTo] = useState('');
  const [transferCreatedAtFrom, setTransferCreatedAtFrom] = useState('');
  const [transferCreatedAtTo, setTransferCreatedAtTo] = useState('');
  const [transferDateFromTime, setTransferDateFromTime] = useState('');
  const [transferDateToTime, setTransferDateToTime] = useState('');
  const [transferCreatedAtFromTime, setTransferCreatedAtFromTime] = useState('');
  const [transferCreatedAtToTime, setTransferCreatedAtToTime] = useState('');
  // Category filters
  const [categories, setCategories] = useState([]);
  const [subcategories, setSubcategories] = useState([]);
  const [selectedCategory, setSelectedCategory] = useState('');
  const [selectedSubcategory, setSelectedSubcategory] = useState('');
  // Date filters for stock (date required, time optional)
  const [stockLastUpdatedFrom, setStockLastUpdatedFrom] = useState('');
  const [stockLastUpdatedTo, setStockLastUpdatedTo] = useState('');
  const [stockLastUpdatedFromTime, setStockLastUpdatedFromTime] = useState('');
  const [stockLastUpdatedToTime, setStockLastUpdatedToTime] = useState('');
  // Waybill filters. The number is a partial match and the dates bound the date printed on the
  // paper — which is not the same thing as when the row was last touched, so it gets its own pair.
  const [stockIrsaliyeNo, setStockIrsaliyeNo] = useState('');
  const [stockIrsaliyeDateFrom, setStockIrsaliyeDateFrom] = useState('');
  const [stockIrsaliyeDateTo, setStockIrsaliyeDateTo] = useState('');
  // Stock list sorting
  const [stockSortBy, setStockSortBy] = useState('lastUpdated'); // 'warehouse' | 'lastUpdated' | 'quantity'
  const [stockSortDir, setStockSortDir] = useState('desc'); // 'asc' | 'desc'

  // Modal states
  const [confirmModal, setConfirmModal] = useState({ show: false, title: '', message: '', onConfirm: null });
  const [errorModal, setErrorModal] = useState({ show: false, title: '', message: '' });
  const [errorDetailsModal, setErrorDetailsModal] = useState({ show: false, title: '', errors: [] });
  const [notesModal, setNotesModal] = useState({ show: false, notes: '', transferId: null, title: '' });
  const [cancellationModal, setCancellationModal] = useState({ show: false, transferId: null, reason: '' });
  const [completionModal, setCompletionModal] = useState({
    show: false,
    transferId: null,
    note: '',
    message: '',
    transfer: null,
  });
  const [auditModal, setAuditModal] = useState({ show: false, entityType: null, entityId: null });
  const [pendingStockId, setPendingStockId] = useState(null);
  const [showExcelModal, setShowExcelModal] = useState(false);
  const [excelUploading, setExcelUploading] = useState(false);
  const [excelFile, setExcelFile] = useState(null);
  const [excelWarehouseId, setExcelWarehouseId] = useState(null);
  const [excelResult, setExcelResult] = useState(null);
  const [showApprovalModal, setShowApprovalModal] = useState(false);
  const [showMyRequestsModal, setShowMyRequestsModal] = useState(false);
  const [lockCustomerTransfer, setLockCustomerTransfer] = useState(false);
  const [highlightedStockId, setHighlightedStockId] = useState(null);
  const [pendingRequestsCount, setPendingRequestsCount] = useState(0);
  const [selectedStocks, setSelectedStocks] = useState([]);
  const [selectedTransfers, setSelectedTransfers] = useState([]);
  const [successToast, setSuccessToast] = useState({ show: false, message: '' });
  const toastTimeoutRef = useRef(null);
  const [transferActionState, setTransferActionState] = useState({});

  const buildStockFilterParams = useCallback(() => {
    const categoryId = selectedCategory ? Number(selectedCategory) : undefined;
    const subCategoryId = selectedSubcategory ? Number(selectedSubcategory) : undefined;
    const normalizedBrandId = brandId != null ? Number(brandId) : undefined;
    const normalizedColorId = colorId != null ? Number(colorId) : undefined;
    const normalizedWarehouseIds = Array.isArray(selectedWarehouseIds)
      ? selectedWarehouseIds.map((id) => Number(id)).filter((id) => !Number.isNaN(id))
      : [];
    const normalizedSearch = searchTerm ? searchTerm.trim() : undefined;

    // Date + optional time (HH:mm): no time = full day, with time = that moment
    const fromTimeStr = stockLastUpdatedFromTime
      ? stockLastUpdatedFromTime.length === 5
        ? stockLastUpdatedFromTime + ':00'
        : stockLastUpdatedFromTime
      : '00:00:00';
    const toTimeStr = stockLastUpdatedToTime
      ? stockLastUpdatedToTime.length === 5
        ? stockLastUpdatedToTime + ':59.999'
        : stockLastUpdatedToTime
      : '23:59:59.999';
    const lastUpdatedFrom = stockLastUpdatedFrom
      ? new Date(stockLastUpdatedFrom + 'T' + fromTimeStr).toISOString()
      : undefined;
    const lastUpdatedTo = stockLastUpdatedTo
      ? new Date(stockLastUpdatedTo + 'T' + toTimeStr).toISOString()
      : undefined;

    return {
      brandId: Number.isNaN(normalizedBrandId) ? undefined : normalizedBrandId,
      colorId: Number.isNaN(normalizedColorId) ? undefined : normalizedColorId,
      // Backend binds List<Long> from comma-separated values
      warehouseIds: normalizedWarehouseIds.length ? normalizedWarehouseIds.join(',') : undefined,
      categoryId: Number.isNaN(categoryId) ? undefined : categoryId,
      subCategoryId: Number.isNaN(subCategoryId) ? undefined : subCategoryId,
      reservedOnly: showReserved || undefined,
      consignedOnly: showConsigned || undefined,
      hideOutOfStock: hideOutOfStock || undefined,
      search: normalizedSearch || undefined,
      lastUpdatedFrom: lastUpdatedFrom,
      lastUpdatedTo: lastUpdatedTo,
      // Plain yyyy-MM-dd: the waybill date is a calendar date on paper, not an instant.
      irsaliyeNo: stockIrsaliyeNo.trim() || undefined,
      irsaliyeDateFrom: stockIrsaliyeDateFrom || undefined,
      irsaliyeDateTo: stockIrsaliyeDateTo || undefined,
    };
  }, [
    brandId,
    colorId,
    selectedWarehouseIds,
    selectedCategory,
    selectedSubcategory,
    showReserved,
    showConsigned,
    hideOutOfStock,
    searchTerm,
    stockLastUpdatedFrom,
    stockLastUpdatedTo,
    stockLastUpdatedFromTime,
    stockLastUpdatedToTime,
    stockIrsaliyeNo,
    stockIrsaliyeDateFrom,
    stockIrsaliyeDateTo,
  ]);

  const handleExportToExcel = useCallback(async () => {
    try {
      const params = {
        ...buildStockFilterParams(),
        status: filter,
      };

      // Remove undefined values
      Object.keys(params).forEach((key) => params[key] === undefined && delete params[key]);

      const response = await axios.get('/api/stocks/export', {
        params,
        responseType: 'blob',
      });

      // Create download link
      const url = window.URL.createObjectURL(new Blob([response.data]));
      const link = document.createElement('a');
      link.href = url;

      // Get filename from Content-Disposition header or use default
      const contentDisposition = response.headers['content-disposition'];
      let filename = 'stok-raporu.xlsx';
      if (contentDisposition) {
        const filenameMatch = contentDisposition.match(/filename[^;=\n]*=((['"]).*?\2|[^;\n]*)/);
        if (filenameMatch && filenameMatch[1]) {
          filename = filenameMatch[1].replace(/['"]/g, '');
        }
      }

      link.setAttribute('download', filename);
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.URL.revokeObjectURL(url);

      setSuccessToast({ show: true, message: 'Excel dosyası başarıyla indirildi.' });
      if (toastTimeoutRef.current) {
        clearTimeout(toastTimeoutRef.current);
      }
      toastTimeoutRef.current = setTimeout(() => {
        setSuccessToast({ show: false, message: '' });
      }, 4000);
    } catch (error) {
      console.error('Error exporting to Excel:', error);
      setErrorModal({
        show: true,
        title: 'Excel Export Hatası',
        message:
          error.response?.data?.message ||
          'Excel dosyası oluşturulurken bir hata oluştu. Lütfen tekrar deneyin.',
      });
    }
  }, [buildStockFilterParams, filter]);

  const fetchStocks = useCallback(
    async (pageOverride = 0, pageSizeOverride) => {
      const size = pageSizeOverride ?? stockPageSize;
      const sortByParam =
        stockSortBy === 'lastUpdated' ? 'lastUpdated' : stockSortBy === 'quantity' ? 'quantity' : 'warehouse';
      const params = {
        ...buildStockFilterParams(),
        page: pageOverride,
        size,
        status: filter,
        sortBy: sortByParam,
        sortDir: stockSortDir,
      };

      const response = await axios.get('/api/stocks', { params });
      const data = response.data || {};
      const content = Array.isArray(data.content) ? data.content : [];

      setStocks(content);
      setStockPage(data.page ?? pageOverride);
      setTotalStockCount(typeof data.totalElements === 'number' ? data.totalElements : content.length);
      setStockTotalPages(typeof data.totalPages === 'number' ? data.totalPages : 0);
      return data;
    },
    [stockPageSize, filter, stockSortBy, stockSortDir, buildStockFilterParams]
  );

  const fetchStockStatusCounts = useCallback(async () => {
    const baseParams = buildStockFilterParams();
    const createParams = (status) => ({
      ...baseParams,
      status,
      page: 0,
      size: 1,
      sortBy: 'lastUpdated',
      sortDir: 'desc',
    });
    try {
      const [allRes, lowRes, outRes] = await Promise.all([
        axios.get('/api/stocks', { params: createParams('all') }),
        axios.get('/api/stocks', { params: createParams('low-stock') }),
        axios.get('/api/stocks', { params: createParams('out-of-stock') }),
      ]);
      setStockStatusCounts({
        all: getTotalElementsFromResponse(allRes.data),
        low: getTotalElementsFromResponse(lowRes.data),
        out: getTotalElementsFromResponse(outRes.data),
      });
    } catch (error) {
      console.error('Error fetching stock status counts:', error);
    }
  }, [buildStockFilterParams]);

  const fetchTotalQuantity = useCallback(async () => {
    const params = {
      ...buildStockFilterParams(),
      status: filter,
    };
    try {
      const res = await axios.get('/api/stocks/total-quantity', { params });
      const total = typeof res.data === 'number' ? res.data : 0;
      setTotalQuantity(total);
    } catch (error) {
      console.error('Error fetching total stock quantity:', error);
      setTotalQuantity(0);
    }
  }, [buildStockFilterParams, filter]);

  const fetchTransfers = useCallback(
    async (page = 0, append = false, pageSizeOverride) => {
      const size = pageSizeOverride ?? transferPageSize;
      try {
        const normalizedProductName = transferProductName
          ? transferProductName.toLocaleLowerCase('tr-TR')
          : undefined;
        const normalizedSku = transferSku ? transferSku.toLocaleLowerCase('tr-TR') : undefined;
        const normalizedDriver = transferDriver ? transferDriver.toLocaleLowerCase('tr-TR') : undefined;
        // Sent as typed: the server normalises both the query and the stored value, so "Ballı"
        // finds "Balli" — lower-casing here would not achieve that.
        const customerQuery = transferCustomer.trim() || undefined;
        const normalizedNotes = transferNotes ? transferNotes.toLocaleLowerCase('tr-TR') : undefined;

        // Date + optional time (HH:mm): no time = full day, with time = that moment
        const toIso = (d, t, end) => {
          if (!d) return undefined;
          const timeStr = end
            ? !t
              ? '23:59:59.999'
              : t.length === 5
                ? t + ':59.999'
                : t.slice(0, 6) + '59.999'
            : !t
              ? '00:00:00'
              : t.length === 5
                ? t + ':00'
                : t;
          return new Date(d + 'T' + timeStr).toISOString();
        };
        const transferDateFromFormatted = toIso(transferDateFrom, transferDateFromTime, false);
        const transferDateToFormatted = toIso(transferDateTo, transferDateToTime, true);
        const createdAtFromFormatted = toIso(transferCreatedAtFrom, transferCreatedAtFromTime, false);
        const createdAtToFormatted = toIso(transferCreatedAtTo, transferCreatedAtToTime, true);

        const params = {
          page,
          size,
          // "Planlı" bir durum değil, durumun üstüne binen bir kesit: sevkiyat PENDING
          // ya da IN_TRANSIT olabilir. Bu yüzden status yerine kendi bayrağıyla gidiyor.
          status:
            transferStatusFilter !== 'ALL' && transferStatusFilter !== 'SCHEDULED'
              ? transferStatusFilter
              : undefined,
          scheduledOnly: transferStatusFilter === 'SCHEDULED' ? true : undefined,
          transferType: transferTypeFilter !== 'ALL' ? transferTypeFilter : undefined,
          productName: normalizedProductName,
          sku: normalizedSku,
          driverName: normalizedDriver,
          customerQuery,
          notes: normalizedNotes,
          sourceWarehouseId: transferSourceWarehouseId || undefined,
          destinationWarehouseId: transferDestinationWarehouseId || undefined,
          transferDateFrom: transferDateFromFormatted,
          transferDateTo: transferDateToFormatted,
          createdAtFrom: createdAtFromFormatted,
          createdAtTo: createdAtToFormatted,
          sort: 'updatedAt,desc',
        };
        // Remove undefined/null so only set filters are sent to API
        Object.keys(params).forEach((k) => {
          if (params[k] === undefined || params[k] === null || params[k] === '') delete params[k];
        });
        const endpoint = isAdmin ? '/api/stock-transfers' : '/api/stock-transfers/current-user';
        const response = await axios.get(endpoint, { params });
        const data = response.data || {};
        const content = Array.isArray(data.content) ? data.content : Array.isArray(data) ? data : [];
        setTransfers((prev) => (append ? [...prev, ...content] : content));
        setTransferPage(data.page ?? page);
        setTransferTotalCount((prevCount) => {
          if (typeof data.totalElements === 'number') {
            return data.totalElements;
          }
          return append ? prevCount + content.length : content.length;
        });
        setTransferTotalPages(typeof data.totalPages === 'number' ? data.totalPages : 0);

        const metadata = data.metadata || {};
        setTransferStatusCounts(metadata.statusCounts || {});
        setTransferTypeCounts(metadata.transferTypeCounts || {});
        return data;
      } catch (error) {
        console.error('Error fetching transfers:', error);
        throw error;
      }
    },
    [
      isAdmin,
      transferStatusFilter,
      transferTypeFilter,
      transferProductName,
      transferSku,
      transferDriver,
      transferCustomer,
      transferNotes,
      transferSourceWarehouseId,
      transferDestinationWarehouseId,
      transferPageSize,
      transferDateFrom,
      transferDateTo,
      transferCreatedAtFrom,
      transferCreatedAtTo,
      transferDateFromTime,
      transferDateToTime,
      transferCreatedAtFromTime,
      transferCreatedAtToTime,
    ]
  );

  const fetchAllData = useCallback(async () => {
    // Kendi hatasını kendi gösterir; stok sayfasının açılmasını bekletmez.
    reloadShortages();
    try {
      setLoading(true);

      // Fetch all products by making multiple requests if needed
      // Sort by updatedAt DESC to show recently added/updated products first
      let allProducts = [];
      let currentPage = 0;
      const pageSize = 250; // Maximum allowed by backend
      let hasMore = true;

      while (hasMore) {
        const response = await axios.get('/api/products', {
          params: {
            page: currentPage,
            size: pageSize,
            sortBy: 'updatedAt',
            sortDir: 'desc',
          },
        });
        const data = response.data || {};
        const productsList = Array.isArray(data.content) ? data.content : Array.isArray(data) ? data : [];
        allProducts = [...allProducts, ...productsList];

        // Check if there are more pages
        if (data.totalPages !== undefined) {
          hasMore = currentPage + 1 < data.totalPages;
          currentPage++;
        } else {
          // Non-paginated response or single page
          hasMore = false;
        }
      }

      const calls = [
        Promise.resolve({ data: allProducts }), // Use fetched products
        axios.get('/api/warehouses'),
      ];

      // Fetch pending requests count for admins
      if (role === 'ADMIN') {
        calls.push(
          axios.get('/api/stock-requests/pending/count'),
          axios.get('/api/stock-transfers/approvals/count')
        );
      }

      const results = await Promise.all(calls);

      let index = 0;
      const productsData = results[index++].data;
      const warehousesData = results[index++].data;
      // Handle paginated response
      setProducts(
        Array.isArray(productsData)
          ? productsData
          : Array.isArray(productsData?.content)
            ? productsData.content
            : []
      );
      setWarehouses(
        Array.isArray(warehousesData)
          ? warehousesData
          : Array.isArray(warehousesData?.content)
            ? warehousesData.content
            : []
      );

      if (role === 'ADMIN') {
        const stockPendingResult = results[index] || null;
        const transferPendingResult = results[index + 1] || null;
        index += 2;
        const stockPending = stockPendingResult?.data?.count || 0;
        const transferPending = transferPendingResult?.data?.count || 0;
        setPendingRequestsCount(stockPending + transferPending);
      }
    } catch (error) {
      console.error('Error fetching data:', error);
      setError('Veriler yüklenirken hata oluştu');
    } finally {
      setLoading(false);
    }
  }, [role, reloadShortages]);
  const handleStockPageSizeChange = async (e) => {
    const newSize = Number(e.target.value);
    setStockPageSize(newSize);
    setStockPage(0);
    try {
      await fetchStocks(0, newSize);
    } catch (error) {
      console.error('Error changing stock page size:', error);
      setError('Stok verileri yüklenirken hata oluştu');
    }
  };

  const handleTransferPageSizeChange = async (e) => {
    const newSize = Number(e.target.value);
    setTransferPageSize(newSize);
    setTransferPage(0);
    try {
      await fetchTransfers(0, false, newSize);
    } catch (error) {
      console.error('Error changing transfer page size:', error);
      setError('Transfer verileri yüklenirken hata oluştu');
    }
  };

  const loadTransferDetailPhotos = async (transfer) => {
    if (!transfer || !Array.isArray(transfer.items)) {
      setTransferDetailPhotos({});
      return;
    }
    try {
      const photos = {};
      await Promise.all(
        transfer.items.map(async (item) => {
          if (!item.id) return;
          try {
            const resp = await axios.get(`/api/stock-transfer-items/${item.id}/photo`);
            photos[item.id] = resp.data;
          } catch {
            // no photo for this item
          }
        })
      );
      setTransferDetailPhotos(photos);
    } catch (e) {
      console.error('Error loading transfer item photos for detail modal', e);
      setTransferDetailPhotos({});
    }
  };

  const handleDetailPhotoChange = async (transfer, item, file) => {
    if (!file || !item?.id) return;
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

      // After the photo is updated, re-fetch the metadata for that item
      try {
        const metaResp = await axios.get(`/api/stock-transfer-items/${item.id}/photo`);
        setTransferDetailPhotos((prev) => ({
          ...prev,
          [item.id]: metaResp.data,
        }));
        // Add a timestamp for cache-busting
        setPhotoUpdateTimestamps((prev) => ({
          ...prev,
          [item.id]: Date.now(),
        }));
      } catch (metaError) {
        // If the metadata fetch fails, reload the entire transfer
        await loadTransferDetailPhotos(transfer);
      }

      showSuccessToast('Fotoğraf başarıyla güncellendi.');
    } catch (error) {
      console.error('Error updating transfer item photo from detail modal', error);
      setErrorModal({
        show: true,
        title: 'Fotoğraf Güncellenemedi',
        message: 'Transfer satırı fotoğrafı güncellenirken bir hata oluştu. Lütfen tekrar deneyin.',
      });
    }
  };

  const handleDetailPhotoRemove = async (transfer, item) => {
    if (!item?.id) return;
    try {
      const headers = isAdmin ? await requireAdminSecurityHeaders() : {};
      if (headers === null) return;
      await axios.delete(`/api/stock-transfer-items/${item.id}/photo`, { headers });
      // Remove from state after the photo is deleted
      setTransferDetailPhotos((prev) => {
        const updated = { ...prev };
        delete updated[item.id];
        return updated;
      });
      showSuccessToast('Fotoğraf kaldırıldı.');
    } catch (error) {
      if (error?.message?.startsWith('ADMIN_SECURITY')) return;
      console.error('Error removing transfer item photo from detail modal', error);
      setErrorModal({
        show: true,
        title: 'Fotoğraf Kaldırılamadı',
        message: 'Transfer satırı fotoğrafı silinirken bir hata oluştu. Lütfen tekrar deneyin.',
      });
    }
  };

  const openTransferDetailModal = (transfer, options = {}) => {
    // focusReceipt: listedeki Makbuz düğmesinden gelindiğinde panel kendiliğinden
    // görünür olsun. Panel bilgi kartlarının altında kalıyor ve makbuz için detayı
    // açan kişinin her seferinde aşağı kaydırması gerekiyordu.
    setTransferDetailModal({ show: true, transfer, focusReceipt: !!options.focusReceipt });
    loadTransferDetailPhotos(transfer);
  };

  const openTransferById = async (transferId) => {
    try {
      const { data } = await axios.get(`/api/stock-transfers/${transferId}`);
      openTransferDetailModal(data, { focusReceipt: true });
    } catch (err) {
      showToast(err.response?.data?.message || 'Sevkiyat açılamadı. Lütfen tekrar deneyin.', 'error');
    }
  };

  const openTransferLightbox = (transfer, items, photos, activeItemId) => {
    const images = (items || [])
      .map((item) => {
        const meta = photos[item.id];
        if (!meta) return null;
        const src = meta.viewUrl || meta.thumbnailUrl;
        if (!src) return null;
        return {
          src,
          title: `${item.product?.name || 'Ürün'} • ${item.product?.sku || ''}`.trim(),
        };
      })
      .filter(Boolean);

    if (images.length === 0) return;

    const activeMeta = photos[activeItemId];
    const activeSrc = activeMeta?.viewUrl || activeMeta?.thumbnailUrl;
    const startIndex = Math.max(
      0,
      images.findIndex((img) => img.src === activeSrc)
    );

    setTransferLightbox({
      show: true,
      images,
      index: startIndex === -1 ? 0 : startIndex,
    });
  };

  const closeTransferDetailModal = () => {
    setTransferDetailModal({ show: false, transfer: null });
    // Pencerede makbuz düzeltilmiş, teslimat kapatılmış ya da iade alınmış olabilir.
    reloadShortages();
  };

  /**
   * Attaches (or detaches) the recipient's e-commerce account. Deliveries are often written
   * down before anyone knows whether the customer has an account, so this stays available
   * long after the shipment was created.
   */
  /**
   * Folds a server-returned transfer back into the open detail modal and the list row.
   *
   * Refetching instead would be simpler but unusable here: fetchAllData raises the
   * page-level loading flag, and this component then renders a bare spinner in place of
   * everything — including the modal the user is still working in.
   */
  const applyTransferUpdate = useCallback((updated) => {
    if (!updated?.id) return;
    setTransferDetailModal((prev) =>
      prev.transfer && prev.transfer.id === updated.id
        ? { ...prev, transfer: { ...prev.transfer, ...updated } }
        : prev
    );
    setTransfers((prev) => prev.map((t) => (t.id === updated.id ? { ...t, ...updated } : t)));
  }, []);

  const linkTransferCustomer = async (transferId, customer) => {
    try {
      const response = await axios.put(`/api/stock-transfers/${transferId}/customer`, {
        customerId: customer?.id ?? null,
      });
      const updated = response.data;
      setTransferDetailModal((prev) =>
        prev.transfer && prev.transfer.id === transferId ? { ...prev, transfer: updated } : prev
      );
      setTransfers((prev) => prev.map((t) => (t.id === transferId ? { ...t, ...updated } : t)));
      showToast(
        customer ? 'Sevkiyat müşteri kaydıyla eşleştirildi.' : 'Müşteri eşleştirmesi kaldırıldı.',
        'success'
      );
    } catch (err) {
      showToast(err.response?.data?.message || 'Müşteri eşleştirmesi güncellenemedi.', 'error');
    }
  };

  const handleStockPageChange = (newPage) => {
    const total = stockTotalPages || 0;
    if (newPage < 0 || (total > 0 && newPage >= total) || newPage === stockPage) {
      return;
    }
    setStockPage(newPage);
  };

  const handleTransferPageChange = (newPage) => {
    const total = transferTotalPages || 0;
    if (newPage < 0 || (total > 0 && newPage >= total) || newPage === transferPage) {
      return;
    }
    setTransferPage(newPage);
  };

  useEffect(() => {
    fetchStocks(stockPage);
  }, [fetchStocks, stockPage]);

  useEffect(() => {
    fetchStockStatusCounts();
  }, [fetchStockStatusCounts]);

  useEffect(() => {
    fetchTotalQuantity();
  }, [fetchTotalQuantity]);

  useEffect(() => {
    fetchAllData();
  }, [fetchAllData]);

  useEffect(() => {
    if (showTransferHistory) {
      fetchTransfers(transferPage, false);
    }
  }, [showTransferHistory, fetchTransfers, transferPage]);

  useEffect(() => {
    setStockPage(0);
  }, [
    filter,
    searchTerm,
    selectedCategory,
    selectedSubcategory,
    showReserved,
    showConsigned,
    hideOutOfStock,
    brandId,
    colorId,
    selectedWarehouseIds,
    stockSortBy,
    stockSortDir,
    stockLastUpdatedFrom,
    stockLastUpdatedTo,
    stockLastUpdatedFromTime,
    stockLastUpdatedToTime,
    stockIrsaliyeNo,
    stockIrsaliyeDateFrom,
    stockIrsaliyeDateTo,
  ]);

  useEffect(() => {
    setTransferPage(0);
  }, [
    transferStatusFilter,
    transferTypeFilter,
    transferProductName,
    transferSku,
    transferDriver,
    transferCustomer,
    transferNotes,
    transferSourceWarehouseId,
    transferDestinationWarehouseId,
    transferDateFrom,
    transferDateTo,
    transferCreatedAtFrom,
    transferCreatedAtTo,
    transferDateFromTime,
    transferDateToTime,
    transferCreatedAtFromTime,
    transferCreatedAtToTime,
  ]);

  // Fetch main categories on mount
  useEffect(() => {
    const fetchMainCategories = async () => {
      try {
        // Fetch ALL categories (no pagination on backend)
        const response = await axios.get('/api/categories/top-level');
        const categoriesData = response.data;
        const list = Array.isArray(categoriesData?.content)
          ? categoriesData.content
          : Array.isArray(categoriesData)
            ? categoriesData
            : [];
        const normalized = list.map((cat) => ({
          ...cat,
          children: Array.isArray(cat.children)
            ? cat.children
            : Array.isArray(cat.subcategories)
              ? cat.subcategories
              : [],
        }));
        setCategories(normalized);
      } catch (error) {
        // noop
      }
    };
    fetchMainCategories();
  }, []);

  // Fetch subcategories when a main category is selected
  useEffect(() => {
    const fetchSubs = async () => {
      if (!selectedCategory) {
        setSubcategories([]);
        setSelectedSubcategory('');
        return;
      }
      const parent = categories.find((cat) => cat.id?.toString() === String(selectedCategory));
      if (parent && Array.isArray(parent.children) && parent.children.length > 0) {
        setSubcategories(parent.children);
        setSelectedSubcategory('');
        return;
      }
      try {
        const response = await axios.get(`/api/categories/${selectedCategory}/subcategories`);
        setSubcategories(response.data);
        setSelectedSubcategory('');
      } catch (error) {
        setSubcategories([]);
        setSelectedSubcategory('');
      }
    };
    fetchSubs();
  }, [selectedCategory, categories]);

  // Initialize filters from query params
  // React to query string changes (navigation within app)
  useEffect(() => {
    const params = new URLSearchParams(location.search);
    const f = params.get('filter');
    const b = params.get('brandId');
    const c = params.get('colorId');
    const w = params.get('warehouseId');
    const ws = params.get('warehouseIds');
    const stockIdParam = params.get('stockId');
    const transferIdParam = params.get('transferId');
    const auditStockIdParam = params.get('auditStockId');
    const auditTransferIdParam = params.get('auditTransferId');
    if (f === 'low-stock' || f === 'out-of-stock' || f === 'all') setFilter(f);
    // Bağlantı stok tablosunun bir satırına ya da süzgecine gidiyor; eksik listesi önünde durmasın.
    if (f || stockIdParam || params.get('highlight')) setShortageView(null);
    if (b) setBrandId(Number(b));
    if (c) setColorId(Number(c));
    if (ws) {
      const ids = String(ws)
        .split(',')
        .map((s) => Number(s.trim()))
        .filter((n) => !Number.isNaN(n));
      setSelectedWarehouseIds(ids);
    } else if (w) {
      const idNum = Number(w);
      setSelectedWarehouseIds(Number.isNaN(idNum) ? [] : [idNum]);
    } else {
      setSelectedWarehouseIds([]);
    }
    if (stockIdParam) setPendingStockId(Number(stockIdParam));
    if (transferIdParam) {
      // Open transfer history and highlight by filtering to ALL
      setShowTransferHistory(true);
      // No direct single transfer view page exists; focus by opening history
      setTimeout(() => {
        fetchTransfers(0, false);
      }, 0);
    }
    if (auditStockIdParam) {
      const idNum = Number(auditStockIdParam);
      if (!Number.isNaN(idNum)) {
        setAuditModal({ show: true, entityType: 'Stock', entityId: idNum });
      }
    }
    if (auditTransferIdParam) {
      const idNum = Number(auditTransferIdParam);
      if (!Number.isNaN(idNum)) {
        setAuditModal({ show: true, entityType: 'StockTransfer', entityId: idNum });
      }
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [location.search]);

  // Listen to global event to open audit directly from Navbar without navigation
  useEffect(() => {
    const handler = (e) => {
      const detail = e?.detail || {};
      if (detail.entityType && detail.entityId) {
        setAuditModal({ show: true, entityType: detail.entityType, entityId: Number(detail.entityId) });
      }
    };
    window.addEventListener('open-audit', handler);
    return () => window.removeEventListener('open-audit', handler);
  }, []);

  // Listen to global event to open stock approval modal from Navbar
  const [approvalModalTab, setApprovalModalTab] = useState('stock');

  useEffect(() => {
    const handler = (event) => {
      const tab = event.detail?.tab || 'stock';
      setApprovalModalTab(tab);
      setShowApprovalModal(true);
    };
    window.addEventListener('open-stock-approval', handler);
    return () => window.removeEventListener('open-stock-approval', handler);
  }, []);

  // Check URL parameter to open approval modal
  useEffect(() => {
    const params = new URLSearchParams(location.search);
    if (params.get('openApproval') === 'true') {
      const tab = params.get('tab') || 'stock';
      setApprovalModalTab(tab);
      setShowApprovalModal(true);
      // Clean up URL parameter
      params.delete('openApproval');
      params.delete('tab');
      const newSearch = params.toString();
      const newUrl = newSearch ? `${location.pathname}?${newSearch}` : location.pathname;
      window.history.replaceState({}, '', newUrl);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [location.search]);

  // Open quick adjustment modal when stocks loaded and pendingStockId exists
  useEffect(() => {
    if (!pendingStockId || !Array.isArray(stocks) || stocks.length === 0) return;
    const s = stocks.find((x) => x.id === pendingStockId);
    if (s) {
      setQuickAdjustModal({ show: true, stock: s, type: 'add' });
      setPendingStockId(null);
    }
  }, [stocks, pendingStockId]);

  useEffect(() => {
    if (!selectedStocks.length) return;
    setSelectedStocks((prev) => prev.filter((id) => stocks.some((stock) => stock.id === id)));
  }, [stocks, selectedStocks.length]);

  // Handle highlight parameter from URL (for direct navigation from audit logs)
  useEffect(() => {
    const params = new URLSearchParams(location.search);
    const highlightId = params.get('highlight');
    if (!highlightId) return;

    const stockId = parseInt(highlightId, 10);
    if (!Number.isFinite(stockId)) return;

    let attempts = 0;
    const maxAttempts = 20;
    let clearHighlightTimeoutId = null;

    const applyHighlight = () => {
      // Always set highlighted ID so CSS animation can kick in once element exists
      setHighlightedStockId(stockId);

      const element = document.getElementById(`stock-${stockId}`);
      if (element) {
        element.scrollIntoView({ behavior: 'smooth', block: 'center' });

        // Clean URL once we successfully scrolled
        params.delete('highlight');
        const newSearch = params.toString();
        const newUrl = newSearch ? `${location.pathname}?${newSearch}` : location.pathname;
        window.history.replaceState({}, '', newUrl);

        // Remove visual highlight after a while
        if (!clearHighlightTimeoutId) {
          clearHighlightTimeoutId = window.setTimeout(() => {
            setHighlightedStockId(null);
          }, 7000);
        }
        return true;
      }
      return false;
    };

    // First immediate attempt (in case list is already rendered)
    if (applyHighlight()) {
      return () => {
        if (clearHighlightTimeoutId) {
          clearTimeout(clearHighlightTimeoutId);
        }
      };
    }

    // Retry for a while until element appears (handles slow renders / pagination)
    const intervalId = window.setInterval(() => {
      attempts += 1;
      const done = applyHighlight();
      if (done || attempts >= maxAttempts) {
        window.clearInterval(intervalId);
      }
    }, 300);

    return () => {
      window.clearInterval(intervalId);
      if (clearHighlightTimeoutId) {
        clearTimeout(clearHighlightTimeoutId);
      }
    };
  }, [location.pathname, location.search, stocks.length]);

  // Handle highlightTransfer parameter from URL (for direct navigation from audit logs)
  // Fetch transfer by ID from API so it works even when date/filters hide it from the list
  useEffect(() => {
    const params = new URLSearchParams(location.search);
    const highlightTransferId = params.get('highlightTransfer');
    if (!highlightTransferId) return;

    const transferId = parseInt(highlightTransferId, 10);
    if (!Number.isFinite(transferId)) return;

    let cancelled = false;

    const openAndClean = (transfer) => {
      if (cancelled) return;
      openTransferDetailModal(transfer);
      params.delete('highlightTransfer');
      const newSearch = params.toString();
      const newUrl = newSearch ? `${location.pathname}?${newSearch}` : location.pathname;
      window.history.replaceState({}, '', newUrl);
    };

    // Open transfer history tab so user sees the transfer context
    if (!showTransferHistory) {
      setShowTransferHistory(true);
    }

    // Prefer transfer from current list if present (avoids extra request)
    const fromList = transfers.find((t) => t.id === transferId);
    if (fromList) {
      openAndClean(fromList);
      return;
    }

    // Otherwise fetch by ID so it works when filters (e.g. date) exclude it from the list
    axios
      .get(`/api/stock-transfers/${transferId}`)
      .then((res) => {
        if (cancelled || !res?.data) return;
        openAndClean(res.data);
      })
      .catch(() => {
        if (cancelled) return;
        params.delete('highlightTransfer');
        const newSearch = params.toString();
        const newUrl = newSearch ? `${location.pathname}?${newSearch}` : location.pathname;
        window.history.replaceState({}, '', newUrl);
      });

    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [location.pathname, location.search, showTransferHistory, transfers]);

  const getEffectiveMin = useCallback((stock) => {
    const val = Number(stock?.minStockLevel);
    if (!Number.isFinite(val) || val <= 0) return 2;
    return val;
  }, []);

  const allVisibleStockIds = useMemo(() => stocks.map((stock) => stock.id), [stocks]);
  const areAllVisibleSelected =
    stocks.length > 0 && allVisibleStockIds.every((id) => selectedStocks.includes(id));
  const selectedStockCount = selectedStocks.length;
  const localLowStockCount = useMemo(
    () => stocks.filter((s) => s.quantity <= getEffectiveMin(s) && s.quantity > 0).length,
    [stocks, getEffectiveMin]
  );
  const localOutOfStockCount = useMemo(() => stocks.filter((s) => s.quantity <= 0).length, [stocks]);
  const safeAllCount = Number.isFinite(stockStatusCounts.all)
    ? stockStatusCounts.all
    : totalStockCount || stocks.length;
  const safeLowCount = Number.isFinite(stockStatusCounts.low) ? stockStatusCounts.low : localLowStockCount;
  const safeOutCount = Number.isFinite(stockStatusCounts.out) ? stockStatusCounts.out : localOutOfStockCount;

  const toggleSelectAllVisible = () => {
    if (!stocks.length) return;
    setSelectedStocks((prev) => {
      if (areAllVisibleSelected) {
        return prev.filter((id) => !allVisibleStockIds.includes(id));
      }
      const merged = new Set(prev);
      allVisibleStockIds.forEach((id) => merged.add(id));
      return Array.from(merged);
    });
  };

  const toggleStockSelection = (id) => {
    setSelectedStocks((prev) =>
      prev.includes(id) ? prev.filter((existingId) => existingId !== id) : [...prev, id]
    );
  };

  // Transfer listesi (veya bir makbuz) değiştiğinde rozetleri tazele.
  useEffect(() => {
    const ids = transfers.map((t) => t.id).filter(Boolean);
    if (!ids.length) {
      setTransferReceipts({});
      return undefined;
    }
    let cancelled = false;
    axios
      .post('/api/admin/stock-transfers/receipts/by-transfers', { transferIds: ids })
      .then((res) => {
        if (!cancelled) setTransferReceipts(res.data || {});
      })
      .catch(() => {
        // Rozet ikincil bilgi; alınamazsa liste yine de kullanılabilir kalmalı.
        if (!cancelled) setTransferReceipts({});
      });
    return () => {
      cancelled = true;
    };
  }, [transfers, transferReceiptsVersion]);

  const clearSelectedStocks = () => setSelectedStocks([]);
  const clearSelectedTransfers = () => setSelectedTransfers([]);

  const toggleTransferSelection = (id) => {
    setSelectedTransfers((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const toggleSelectAllVisibleTransfers = () => {
    const allVisibleTransferIds = transfers.map((t) => t.id);
    const allSelected = allVisibleTransferIds.every((id) => selectedTransfers.includes(id));
    if (allSelected) {
      setSelectedTransfers((prev) => prev.filter((id) => !allVisibleTransferIds.includes(id)));
    } else {
      setSelectedTransfers((prev) => [...new Set([...prev, ...allVisibleTransferIds])]);
    }
  };

  const areAllVisibleTransfersSelected =
    transfers.length > 0 && transfers.every((t) => selectedTransfers.includes(t.id));
  const selectedTransferCount = selectedTransfers.length;

  const showSuccessToast = (message) => {
    setSuccessToast({ show: true, message });
    if (toastTimeoutRef.current) {
      clearTimeout(toastTimeoutRef.current);
    }
    toastTimeoutRef.current = setTimeout(() => {
      setSuccessToast({ show: false, message: '' });
    }, 4000);
  };

  // Toast notification function (for error, warning, success)
  const showToast = (message, type = 'success', duration) => {
    const displayDuration = typeof duration === 'number' ? duration : type === 'success' ? 4000 : 10000;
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
    toast.style.minWidth = '400px';
    toast.style.maxWidth = '600px';
    toast.innerHTML = `
      <div class="d-flex align-items-center">
        <div class="toast-body d-flex align-items-start">
          <i class="fas ${icon} me-2 mt-1"></i>
          <div class="flex-grow-1">${message}</div>
        </div>
        <button type="button" class="btn-close ${
          type === 'success' ? 'btn-close-white' : ''
        } me-2 m-auto" data-bs-dismiss="toast" aria-label="Kapat"></button>
      </div>
    `;
    document.body.appendChild(toast);
    setTimeout(() => {
      try {
        toast.classList.remove('show');
        setTimeout(() => {
          try {
            document.body.removeChild(toast);
          } catch {}
        }, 300);
      } catch {}
    }, displayDuration);
  };

  // Makbuz indirme yardımcıları. showToast'tan sonra tanımlı olmaları gerekiyor.
  const downloadTransferReceiptPdf = useCallback(async (transferId, receiptNo) => {
    try {
      const res = await axios.get(`/api/admin/stock-transfers/${transferId}/receipt/pdf`, {
        responseType: 'blob',
      });
      const url = window.URL.createObjectURL(new Blob([res.data], { type: 'application/pdf' }));
      const link = document.createElement('a');
      link.href = url;
      link.download = `makbuz-${receiptNo || transferId}.pdf`;
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.URL.revokeObjectURL(url);
    } catch (e) {
      showToast(e?.response?.data?.message || 'Makbuz indirilemedi.', 'error');
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const downloadSelectedReceipts = useCallback(async (ids) => {
    if (!ids || !ids.length) return;
    setBulkReceiptBusy(true);
    try {
      const res = await axios.post(
        '/api/admin/stock-transfers/receipts/bulk-pdf',
        { transferIds: ids },
        { responseType: 'blob' }
      );
      const url = window.URL.createObjectURL(new Blob([res.data], { type: 'application/pdf' }));
      const link = document.createElement('a');
      link.href = url;
      link.download = `makbuzlar-${ids.length}-adet.pdf`;
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.URL.revokeObjectURL(url);
    } catch (e) {
      // responseType blob olduğu için hata gövdesi de blob geliyor; okunabilir hâle getir.
      let message = 'Makbuzlar indirilemedi.';
      try {
        const text = await e?.response?.data?.text?.();
        if (text) message = JSON.parse(text).message || message;
      } catch {
        /* gövde okunamadıysa genel mesaj kalsın */
      }
      showToast(message, 'error');
    } finally {
      setBulkReceiptBusy(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const {
    askCode: askSecurityCode,
    SecurityCodePrompt,
    closePrompt: closeSecurityPrompt,
  } = useSecurityCodePrompt();

  const adminSecurityErrorCodes = new Set([
    'AUTH_002',
    'AUTH_003',
    'AUTH_004',
    'AUTH_005',
    'AUTH_006',
    'AUTH_007',
    'ADMIN_SECURITY_CODE_REQUIRED',
    'INVALID_ADMIN_SECURITY_CODE',
    'ADMIN_SECURITY_CODE_MISMATCH',
  ]);

  const parseSecurityError = (error) => {
    const data = error?.response?.data;
    const code = data?.code || data?.errorCode;
    const msg = data?.message || data?.error || error?.message || 'Beklenmeyen bir hata oluştu';
    return { code, msg };
  };

  const requireAdminSecurityHeaders = async () => {
    if (!isAdmin) return {};
    const code = await askSecurityCode();
    if (code === null) {
      return null; // user cancelled, do not show as an error
    }
    return { 'X-ADMIN-SECURITY-CODE': code };
  };

  const normalizeFailedRowsPayload = (failedRowsPayload) => {
    if (!failedRowsPayload) return [];
    if (Array.isArray(failedRowsPayload)) return failedRowsPayload;
    if (typeof failedRowsPayload === 'string') {
      try {
        const parsed = JSON.parse(failedRowsPayload);
        return Array.isArray(parsed) ? parsed : [];
      } catch (err) {
        console.warn('Failed rows JSON parse error:', err);
        return [];
      }
    }
    return [];
  };

  const showMissingFieldsToast = (failedRowsPayload) => {
    const missingRows = normalizeFailedRowsPayload(failedRowsPayload).filter(
      (row) => row?.reason && row.reason.toLowerCase().includes('eksik zorunlu alan')
    );
    if (missingRows.length === 0) return;

    const maxRowsToDisplay = 8;
    const rowsToDisplay = missingRows.slice(0, maxRowsToDisplay);
    const listItems = rowsToDisplay
      .map((row) => {
        const rowNumber = row?.rowNumber ?? '-';
        const productName = row?.productName || 'Ürün adı yok';
        const sku = row?.sku || '-';
        const reason = row?.reason || '';
        return `<li class="mb-2"><span class="fw-semibold">Satır ${rowNumber}</span> - ${productName} (SKU: ${sku})<br/><span class="text-muted">${reason}</span></li>`;
      })
      .join('');

    const toast = document.createElement('div');
    toast.className = 'toast align-items-start text-bg-warning border-0 position-fixed top-0 end-0 m-3 show';
    toast.style.zIndex = '10001';
    toast.style.minWidth = '420px';
    toast.style.maxWidth = '700px';
    toast.style.whiteSpace = 'normal';
    toast.innerHTML = `
      <div class="d-flex align-items-start">
        <div class="toast-body">
          <div class="fw-bold mb-2"><i class="fas fa-exclamation-triangle me-2"></i>Zorunlu alanları eksik olan satırlar</div>
          <ul class="mb-2 ps-3 small">${listItems}</ul>
          ${
            missingRows.length > maxRowsToDisplay
              ? `<div class="small text-muted">Toplam ${missingRows.length} satırda zorunlu alan eksik. Tüm listeyi "Başarısız Satırlar" üzerinden görüntüleyebilirsiniz.</div>`
              : '<div class="small text-muted">Lütfen bu satırlardaki zorunlu alanları doldurup yüklemeyi tekrar deneyin.</div>'
          }
        </div>
        <button type="button" class="btn-close me-2 mt-2" data-bs-dismiss="toast" aria-label="Kapat"></button>
      </div>
    `;

    document.body.appendChild(toast);
    const removeToast = () => {
      try {
        toast.classList.remove('show');
        setTimeout(() => {
          try {
            document.body.removeChild(toast);
          } catch {}
        }, 300);
      } catch {}
    };
    toast.querySelector('.btn-close')?.addEventListener('click', removeToast);
    setTimeout(removeToast, 20000);
  };

  // Function that builds a detailed message for an Excel upload error
  const getExcelUploadErrorMessage = (error) => {
    // Network error (no internet connection or the server is unreachable)
    if (!error.response) {
      if (error.code === 'ECONNABORTED' || error.message?.includes('timeout')) {
        return 'İstek zaman aşımına uğradı. Dosya çok büyük olabilir veya internet bağlantınız yavaş olabilir. Lütfen daha küçük bir dosya deneyin veya internet bağlantınızı kontrol edin.';
      }
      if (error.message?.includes('Network Error') || error.code === 'ERR_NETWORK') {
        return 'Sunucuya bağlanılamıyor. Lütfen internet bağlantınızı kontrol edin ve tekrar deneyin.';
      }
      return 'Bilinmeyen bir hata oluştu. Lütfen internet bağlantınızı kontrol edin ve tekrar deneyin.';
    }

    const status = error.response?.status;
    const data = error.response?.data;
    const errorMessage = typeof data === 'string' ? data : data?.message || data?.error || '';

    // Error messages by HTTP status code
    switch (status) {
      case 400:
        if (errorMessage.includes('Warehouse not found') || errorMessage.includes('Depo bulunamadı')) {
          return 'Seçilen depo bulunamadı. Lütfen geçerli bir depo seçtiğinizden emin olun.';
        }
        if (
          errorMessage.includes('file') ||
          errorMessage.includes('dosya') ||
          errorMessage.includes('format')
        ) {
          return 'Dosya formatı geçersiz. Lütfen .xlsx uzantılı bir Excel dosyası yüklediğinizden emin olun.';
        }
        if (errorMessage.includes('empty') || errorMessage.includes('boş')) {
          return 'Yüklenen dosya boş görünüyor. Lütfen veri içeren bir Excel dosyası yükleyin.';
        }
        if (errorMessage.includes('validation') || errorMessage.includes('doğrulama')) {
          return `Doğrulama hatası: ${errorMessage}. Lütfen Excel dosyanızdaki verileri kontrol edin ve şablonu doğru şekilde doldurduğunuzdan emin olun.`;
        }
        return `Geçersiz istek: ${errorMessage || 'Lütfen Excel dosyanızı kontrol edin ve şablonu doğru şekilde doldurduğunuzdan emin olun.'}`;

      case 401:
        return 'Oturum süreniz dolmuş olabilir. Lütfen sayfayı yenileyin ve tekrar giriş yapın.';

      case 403:
        return 'Bu işlemi yapmak için yetkiniz bulunmuyor. Lütfen yöneticinizle iletişime geçin.';

      case 404:
        return 'İstenen kaynak bulunamadı. Lütfen sayfayı yenileyin ve tekrar deneyin.';

      case 413:
        return 'Yüklenen dosya çok büyük. Lütfen daha küçük bir dosya yükleyin veya dosyanızdaki satır sayısını azaltın.';

      case 415:
        return 'Dosya türü desteklenmiyor. Lütfen sadece .xlsx uzantılı Excel dosyaları yükleyin.';

      case 500:
      case 502:
      case 503:
      case 504:
        if (
          errorMessage.includes('Excel') ||
          errorMessage.includes('workbook') ||
          errorMessage.includes('sheet')
        ) {
          return `Excel dosyası işlenirken hata oluştu: ${errorMessage || 'Dosya bozuk veya geçersiz format olabilir. Lütfen dosyanızı kontrol edin ve şablonu kullanarak yeniden oluşturun.'}`;
        }
        if (errorMessage.includes('IOException') || errorMessage.includes('dosya')) {
          return 'Dosya okunurken hata oluştu. Lütfen dosyanın bozuk olmadığından emin olun ve tekrar deneyin.';
        }
        return `Sunucu hatası: ${errorMessage || 'Sunucuda bir hata oluştu. Lütfen daha sonra tekrar deneyin veya yöneticinizle iletişime geçin.'}`;

      default:
        return (
          errorMessage ||
          `Beklenmeyen bir hata oluştu (${status}). Lütfen tekrar deneyin veya yöneticinizle iletişime geçin.`
        );
    }
  };

  useEffect(() => {
    return () => {
      if (toastTimeoutRef.current) {
        clearTimeout(toastTimeoutRef.current);
      }
    };
  }, []);

  const handleCreateStock = (mode = 'create') => {
    setSelectedStock(null);
    setStockFormMode(mode);
    setShowForm(true);
  };

  const handleCreateStockRequest = () => {
    showToast('Stok ekleme talebi oluşturacaksınız. Kayıtlar yönetici onayına gidecek.', 'warning');
    handleCreateStock('request');
  };

  const handleQuickAdd = (stock) => {
    setQuickAdjustModal({ show: true, stock, type: 'add' });
  };

  const handleQuickRemove = (stock) => {
    setQuickAdjustModal({ show: true, stock, type: 'remove' });
  };

  const handleStockSettings = (stock) => {
    setSelectedStock(stock);
    setShowSettingsModal(true);
  };

  const handleDeleteStock = async (id) => {
    setConfirmModal({
      show: true,
      title: 'Stok Kaydını Sil',
      message: 'Bu stok kaydını silmek istediğinizden emin misiniz? Bu işlem geri alınamaz.',
      confirmText: 'Evet, Sil',
      confirmVariant: 'danger',
      icon: 'trash',
      onConfirm: async () => {
        setConfirmModal({ show: false });
        // If not admin, delete directly
        if (!isAdmin) {
          try {
            await axios.delete(`/api/stocks/${id}`);
            showSuccessToast('Stok kaydı silindi.');
            await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
          } catch (error) {
            const errorData = error?.response?.data;
            const msg = errorData?.message || errorData?.error || 'Beklenmeyen bir durum oluştu';
            setErrorModal({
              show: true,
              title: 'Stok Silme Hatası',
              message: `Stok silinirken hata oluştu: ${msg}`,
            });
          }
          return;
        }

        let lastCode = '';
        let lastErrorMsg = '';
        // eslint-disable-next-line no-constant-condition
        while (true) {
          const code = await askSecurityCode({
            prefill: lastCode,
            errorMessage: lastErrorMsg || (lastCode ? 'Güvenlik şifresi hatalı, tekrar deneyin.' : ''),
            persistOnResolve: true,
          });
          if (code === null) {
            closeSecurityPrompt();
            return;
          }
          lastCode = code;
          lastErrorMsg = '';

          try {
            await axios.delete(`/api/stocks/${id}`, { headers: { 'X-ADMIN-SECURITY-CODE': code } });
            closeSecurityPrompt();
            showSuccessToast('Stok kaydı silindi.');
            await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
            break;
          } catch (error) {
            const errorData = error?.response?.data;
            const errCode = errorData?.code || errorData?.errorCode;
            const msg = errorData?.message || errorData?.error || 'Beklenmeyen bir durum oluştu';
            lastErrorMsg = msg;

            if (!adminSecurityErrorCodes.has(errCode)) {
              closeSecurityPrompt();
              setErrorModal({
                show: true,
                title: 'Stok Silme Hatası',
                message: `Stok silinirken hata oluştu: ${msg}`,
              });
              await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
              break;
            }
            // If it's a security error, keep the modal open and retry
          }
        }
      },
    });
  };

  const handleBatchDeleteStocks = (ids) => {
    if (!ids || ids.length === 0) {
      return;
    }
    setConfirmModal({
      show: true,
      title: 'Seçili Stokları Sil',
      message: `${ids.length} stok kaydını silmek istediğinizden emin misiniz? Bu işlem geri alınamaz.`,
      confirmText: 'Evet, Sil',
      confirmVariant: 'danger',
      icon: 'trash',
      onConfirm: async () => {
        setConfirmModal({ show: false });

        let lastCode = '';
        let lastErrorMsg = '';
        // eslint-disable-next-line no-constant-condition
        while (true) {
          const code = await askSecurityCode({
            prefill: lastCode,
            errorMessage: lastErrorMsg || (lastCode ? 'Güvenlik şifresi hatalı, tekrar deneyin.' : ''),
            persistOnResolve: true,
          });
          if (code === null) {
            closeSecurityPrompt();
            return;
          }
          lastCode = code;
          lastErrorMsg = '';

          try {
            const response = await axios.delete('/api/stocks/bulk', {
              data: ids,
              headers: { 'X-ADMIN-SECURITY-CODE': code },
            });
            const result = response.data;

            if (result.successCount > 0) {
              showSuccessToast(`${result.successCount} stok kaydı başarıyla silindi.`);
            }

            if (result.errors && result.errors.length > 0) {
              const formattedErrors = result.errors.map((err) => ({
                stockId: err.id,
                stockInfo: err.name || `Stok #${err.id}`,
                error: err.errorMessage || 'Bilinmeyen hata',
                errorCode: err.errorCode || null,
                sku: err.sku || null,
              }));

              setErrorDetailsModal({
                show: true,
                title: 'Silinemeyen Stoklar',
                errors: formattedErrors,
              });
            }

            const errorIds = new Set((result.errors || []).map((err) => err.id));
            setSelectedStocks((prev) =>
              prev.filter((id) => {
                if (ids.includes(id)) {
                  return errorIds.has(id);
                }
                return true;
              })
            );

            closeSecurityPrompt();
            await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
            break;
          } catch (error) {
            const errorData = error?.response?.data;
            const errCode = errorData?.code || errorData?.errorCode;
            const msg =
              errorData?.message || errorData?.error || error.message || 'Stoklar silinirken hata oluştu';
            lastErrorMsg = msg;

            if (!adminSecurityErrorCodes.has(errCode)) {
              closeSecurityPrompt();
              setErrorModal({
                show: true,
                title: 'Toplu Silme Hatası',
                message: msg,
              });
              await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
              break;
            }
            // if it's a security error, the loop continues and the modal stays open
          }
        }
      },
    });
  };

  const handleBatchDeleteTransfers = (ids) => {
    if (!ids || ids.length === 0) {
      return;
    }

    // Stronger, status-based warning text
    const transfersById = new Map(transfers.map((t) => [t.id, t]));
    const hasSensitiveStatusInBatch = ids.some((id) => {
      const t = transfersById.get(id);
      return t && (t.status === 'IN_TRANSIT' || t.status === 'PENDING');
    });

    const baseMessage =
      `${ids.length} transfer kaydı ve makbuzları silinecek; her birinin stoğa etkisi geri alınacak ` +
      '(tamamlananlarda ürünler çıkış deposuna geri eklenir, depo transferinde hedef depodan düşülür). ' +
      'Bu işlem geri alınamaz.';
    const sensitiveMessage =
      'Seçili transferler arasında yolda veya planlı olanlar var; bunların rezervasyonu kaldırılacak.\n\n' +
      baseMessage;

    setConfirmModal({
      show: true,
      title: 'Seçili Transferleri Sil',
      message: hasSensitiveStatusInBatch ? sensitiveMessage : baseMessage,
      confirmText: 'Evet, Sil',
      confirmVariant: 'danger',
      icon: 'trash',
      onConfirm: async () => {
        setConfirmModal({ show: false });

        let lastCode = '';
        let lastErrorMsg = '';
        // eslint-disable-next-line no-constant-condition
        while (true) {
          const code = await askSecurityCode({
            prefill: lastCode,
            errorMessage: lastErrorMsg || (lastCode ? 'Güvenlik şifresi hatalı, tekrar deneyin.' : ''),
            persistOnResolve: true,
          });
          if (code === null) {
            closeSecurityPrompt();
            return;
          }
          lastCode = code;
          lastErrorMsg = '';

          try {
            const response = await axios.delete('/api/stock-transfers/bulk', {
              data: ids,
              headers: { 'X-ADMIN-SECURITY-CODE': code },
            });
            const result = response.data;

            if (result.successCount > 0) {
              showSuccessToast(`${result.successCount} transfer başarıyla silindi.`);
            }

            if (result.errors && result.errors.length > 0) {
              const formattedErrors = result.errors.map((err) => ({
                transferId: err.id,
                transferInfo: err.name || `Transfer #${err.id}`,
                error: err.errorMessage || 'Bilinmeyen hata',
                errorCode: err.errorCode || null,
              }));

              setErrorDetailsModal({
                show: true,
                title: 'Silinemeyen Transferler',
                errors: formattedErrors,
              });
            }

            const errorIds = new Set((result.errors || []).map((err) => err.id));
            setSelectedTransfers((prev) =>
              prev.filter((id) => {
                if (ids.includes(id)) {
                  return errorIds.has(id);
                }
                return true;
              })
            );

            closeSecurityPrompt();
            await fetchTransfers(0, false);
            break;
          } catch (error) {
            const { code: errCode, msg } = parseSecurityError(error);
            showToast(msg, 'danger', 8000);
            if (!adminSecurityErrorCodes.has(errCode)) {
              closeSecurityPrompt();
              setErrorModal({
                show: true,
                title: 'Toplu Silme Hatası',
                message: msg,
              });
              await fetchTransfers(0, false);
              break;
            }
            lastErrorMsg = msg || 'Güvenlik şifresi hatalı, tekrar deneyin.';
            // security error; the modal will stay open and ask again
          }
        }
      },
    });
  };

  const handleFormSuccess = async (options = {}) => {
    const shouldClose = options.close !== false;
    if (shouldClose) {
      setShowForm(false);
      clearUrlQuery();
    }
    await Promise.all([fetchAllData(), fetchStocks(0)]);
    if (options.message) {
      showSuccessToast(options.message);
    }
  };

  const handleStockRequestSubmit = async (payload, meta = {}) => {
    if (!Array.isArray(payload) || payload.length === 0) {
      throw new Error('Talep oluşturmak için ürün seçmelisiniz.');
    }

    const notes = meta.additionNote || '';
    // Carried as real fields, not inside the note: on approval the backend stamps them onto the
    // stock row's own columns, so a warehouse user's waybill is as searchable as an admin's.
    const irsaliyeNo = meta.irsaliyeNo || undefined;
    const irsaliyeDate = (irsaliyeNo && meta.irsaliyeDate) || undefined;
    const failures = [];
    let successCount = 0;

    for (const entry of payload) {
      const productId = entry?.product?.id;
      const warehouseId = entry?.warehouse?.id;

      if (!productId || !warehouseId) {
        failures.push({ ...entry, reason: 'Ürün veya depo seçimi eksik.' });
        continue;
      }

      try {
        await axios.post('/api/stock-requests', {
          stockId:
            stocks.find(
              (s) =>
                String(s.product?.id) === String(productId) && String(s.warehouse?.id) === String(warehouseId)
            )?.id ?? null,
          productId,
          warehouseId,
          type: 'ADD',
          quantity: entry.quantity,
          notes,
          irsaliyeNo,
          irsaliyeDate,
        });
        successCount += 1;
      } catch (error) {
        const msg = error?.response?.data?.message || error?.response?.data?.error || 'Talep oluşturulamadı.';
        failures.push({ ...entry, reason: msg });
      }
    }

    if (successCount === 0) {
      const message =
        failures.length === payload.length
          ? 'Uygun stok kaydı bulunamadı veya talep oluşturulamadı. Lütfen ürünlerin depoda tanımlı olduğundan emin olun.'
          : 'Talep oluşturulamadı. Lütfen tekrar deneyin.';
      throw new Error(message);
    }

    await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
    setShowForm(false);
    clearUrlQuery();
    showToast(
      `${successCount} stok ekleme talebi yöneticilere iletildi. Onay sonrası sisteme yansıyacak.`,
      'success'
    );

    if (failures.length > 0) {
      const failureMessages = failures
        .slice(0, 4)
        .map((f) => {
          const name = f?.name || f?.product?.name || 'Ürün';
          const reason = f?.reason || 'İşlenemedi';
          return `• ${name}: ${reason}`;
        })
        .join('<br/>');
      const extra = failures.length > 4 ? `<br/>... ve ${failures.length - 4} kayıt daha` : '';
      showToast(
        `${failures.length} ürün için talep oluşturulamadı:<br/>${failureMessages}${extra}`,
        'warning',
        12000
      );
    }
  };

  const handleFormCancel = () => {
    setShowForm(false);
    clearUrlQuery();
  };

  const handleProductCreated = async (newProduct) => {
    // Add the new product to the beginning of the products list
    if (newProduct?.id) {
      try {
        // Fetch complete product details to ensure consistency
        const response = await axios.get(`/api/products/${newProduct.id}`);
        const fullProduct = response.data;
        setProducts((prev) => [fullProduct, ...prev]);
      } catch (error) {
        console.error('Error fetching new product for parent list:', error);
        // Fallback to adding the product as-is
        setProducts((prev) => [newProduct, ...prev]);
      }
    }
  };

  /**
   * Yerinde yeniler, fetchAllData çağırmaz: o sayfayı yükleniyor ekranına çevirip açık pencereyi
   * söküyor. Haber kayıttan az sonra geldiği için kullanıcı bu arada başka satırın penceresini
   * açmış olabilir; yalnızca kaydı biten satırınki kapanır.
   */
  const handleQuickAdjustSuccess = async (adjusted) => {
    setQuickAdjustModal((prev) =>
      prev.stock === adjusted ? { show: false, stock: null, type: null } : prev
    );
    await Promise.all([
      fetchStocks(stockPage),
      fetchStockStatusCounts(),
      fetchTotalQuantity(),
      reloadShortages(),
    ]);
  };

  const handleSettingsSuccess = async () => {
    setShowSettingsModal(false);
    setSelectedStock(null);
    await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
  };

  const handleStockTransfer = (stock, lockToCustomer = false) => {
    setSelectedStock(stock);
    setLockCustomerTransfer(lockToCustomer);
    setShowTransferModal(true);
  };

  const handleTransferSuccess = async () => {
    setShowTransferModal(false);
    setSelectedStock(null);
    setLockCustomerTransfer(false);
    await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
    if (showTransferHistory) {
      fetchTransfers(0, false);
    }
  };

  const selectStockFilter = (e) => {
    setShortageView(null);
    setFilter(e.target.value);
  };

  const selectShortageView = (e) => {
    setShortageView(e.target.value);
    reloadShortages();
  };

  const handleShowTransferHistory = () => {
    if (showTransferHistory) reloadShortages();
    setShowTransferHistory(!showTransferHistory);
  };

  const handleTransferStatusChange = async (transferId, action, payload = undefined) => {
    const actionKey = `${transferId}-${action}`;
    if (transferActionState[actionKey]) {
      return; // prevent duplicate submissions while a request is in-flight
    }
    setTransferActionState((prev) => ({ ...prev, [actionKey]: true }));
    try {
      const body = payload && Object.keys(payload).length > 0 ? payload : undefined;
      const response = await axios.post(`/api/stock-transfers/${transferId}/${action}`, body);
      const updatedTransfer = response?.data;
      await Promise.all([fetchTransfers(0, false), fetchAllData(), fetchStocks(stockPage)]);
      if (action === 'start' && updatedTransfer?.approvalStatus === 'PENDING') {
        setErrorModal({
          show: true,
          title: 'Onay Talebi Oluşturuldu',
          message: 'Transferi başlatmak için yönetici onayı bekleniyor.',
        });
      }
    } catch (error) {
      const errorData = error?.response?.data;
      let errorMessage = 'Beklenmeyen bir durum oluştu';

      if (errorData) {
        if (errorData.message) {
          errorMessage = errorData.message;
        } else if (errorData.error) {
          errorMessage = errorData.error;
        } else if (typeof errorData === 'string') {
          errorMessage = errorData;
        }
      }

      const actionNames = {
        cancel: 'iptal',
        start: 'başlatma',
        complete: 'tamamlama',
      };
      const actionName = actionNames[action] || action;

      setErrorModal({
        show: true,
        title: 'Transfer İşlemi Hatası',
        message: `Transfer ${actionName} işlemi sırasında hata oluştu: ${errorMessage}`,
      });
    } finally {
      setTransferActionState((prev) => {
        const { [actionKey]: _ignored, ...rest } = prev;
        return rest;
      });
    }
  };

  const handleDeleteTransfer = async (transferId, status) => {
    const isSensitiveStatus = status === 'IN_TRANSIT' || status === 'PENDING';

    setConfirmModal({
      show: true,
      title: 'Transfer Kaydını Sil',
      message: isSensitiveStatus
        ? 'Bu transfer ve makbuzu silinecek. Yoldaysa ya da planlıysa ürünlerin rezervasyonu kaldırılır. Bu işlem geri alınamaz.'
        : 'Bu transfer ve makbuzu silinecek; stoğa etkisi geri alınır: tamamlanmışsa ürünler çıkış deposuna geri eklenir, depo transferinde hedef depodan düşülür. Bu işlem geri alınamaz.',
      confirmText: 'Evet, Sil',
      confirmVariant: 'danger',
      icon: 'trash',
      onConfirm: async () => {
        setConfirmModal({ show: false });
        if (!isAdmin) {
          try {
            const response = await axios.delete(`/api/stock-transfers/${transferId}`);
            if (response?.status === 202 && response?.data?.message) {
              showToast(response.data.message, 'success', 7000);
            } else {
              showSuccessToast('Transfer kaydı silindi.');
            }
            await fetchTransfers(0, false);
          } catch (error) {
            const errorData = error?.response?.data;
            const msg =
              errorData?.message || errorData?.error || error.message || 'Beklenmeyen bir durum oluştu';
            setErrorModal({
              show: true,
              title: 'Transfer Silme Hatası',
              message: `Transfer silinirken hata oluştu: ${msg}`,
            });
          }
          return;
        }

        let lastCode = '';
        let lastErrorMsg = '';
        // eslint-disable-next-line no-constant-condition
        while (true) {
          const code = await askSecurityCode({
            prefill: lastCode,
            errorMessage: lastErrorMsg || (lastCode ? 'Güvenlik şifresi hatalı, tekrar deneyin.' : ''),
            persistOnResolve: true,
          });
          if (code === null) {
            closeSecurityPrompt();
            return;
          }
          lastCode = code;
          lastErrorMsg = '';

          try {
            const response = await axios.delete(`/api/stock-transfers/${transferId}`, {
              headers: { 'X-ADMIN-SECURITY-CODE': code },
            });
            if (response?.status === 202 && response?.data?.message) {
              showToast(response.data.message, 'success', 7000);
            } else {
              showSuccessToast('Transfer kaydı silindi.');
            }
            closeSecurityPrompt();
            await fetchTransfers(0, false);
            break;
          } catch (error) {
            const { code: errCode, msg } = parseSecurityError(error);
            showToast(msg, 'danger', 8000);
            if (!adminSecurityErrorCodes.has(errCode)) {
              closeSecurityPrompt();
              setErrorModal({
                show: true,
                title: 'Transfer Silme Hatası',
                message: `Transfer silinirken hata oluştu: ${msg}`,
              });
              await fetchTransfers(0, false);
              break;
            }
            lastErrorMsg = msg || 'Güvenlik şifresi hatalı, tekrar deneyin.';
          }
        }
      },
    });
  };

  const openCompletionFlow = (transfer, message) => {
    if ((transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY') {
      setCompletionModal({
        show: true,
        transferId: transfer.id,
        note: '',
        message,
        transfer,
      });
      return;
    }

    setConfirmModal({
      show: true,
      title: 'Transferi Tamamla',
      message,
      confirmText: 'Evet, Tamamla',
      confirmVariant: 'success',
      icon: 'check-circle',
      onConfirm: () => {
        setConfirmModal({ show: false });
        handleTransferStatusChange(transfer.id, 'complete');
      },
    });
  };

  const getProductById = (id) => {
    if (!Array.isArray(products)) return null;
    return products.find((p) => p.id === id);
  };

  const getWarehouseById = (id) => {
    return warehouses.find((w) => w.id === id);
  };

  const getTransferItemsList = (transfer) => {
    if (Array.isArray(transfer.items) && transfer.items.length > 0) {
      return transfer.items;
    }
    if (transfer.product) {
      return [
        {
          product: transfer.product,
          quantity: transfer.quantity,
        },
      ];
    }
    return [];
  };

  const getTransferTotalQuantity = (transfer) => {
    if (typeof transfer.totalQuantity === 'number' && transfer.totalQuantity > 0) {
      return transfer.totalQuantity;
    }
    return getTransferItemsList(transfer).reduce((sum, item) => sum + (item.quantity || 0), 0);
  };

  /*
   * Sunucu sayaçları gönderdiyse eksik bir anahtar "sıfır" demektir, "bilinmiyor" değil.
   *
   * Anahtar bazında yoklayan eski hâl, sunucu bir kovayı ilk kez boş döndürdüğünde
   * bozuldu: planlı teslimatlar IN_TRANSIT sayacından düşülüp kendi kovasına alınınca
   * IN_TRANSIT anahtarı yanıttan tamamen kalktı, yedek yol devreye girdi ve sayfadaki
   * satırları sayarak aynı dört kaydı bir de "Yolda" olarak gösterdi. Yedek yol yalnızca
   * sunucudan hiç sayaç gelmediğinde anlamlı.
   */
  const hasServerCounts = (counts) => counts && Object.keys(counts).length > 0;

  const getStatusCount = (status) => {
    if (hasServerCounts(transferStatusCounts)) {
      return transferStatusCounts[status] ?? 0;
    }
    return transfers.filter((t) => t.status === status).length;
  };

  const getTransferTypeCount = (type) => {
    if (hasServerCounts(transferTypeCounts)) {
      return transferTypeCounts[type] ?? 0;
    }
    if (type === 'CUSTOMER_DELIVERY') {
      return transfers.filter((t) => t.transferType === 'CUSTOMER_DELIVERY').length;
    }
    return transfers.filter((t) => (t.transferType || 'WAREHOUSE') === 'WAREHOUSE').length;
  };

  const clearUrlQuery = () => {
    if (typeof window === 'undefined') return;
    const newUrl = `${window.location.pathname}${window.location.hash || ''}`;
    window.history.replaceState({}, '', newUrl);
  };

  const getStockStatus = (stock) => {
    const available = (stock.quantity || 0) - (stock.reservedQuantity || 0) - (stock.consignedQuantity || 0);
    if (available <= 0) return { status: 'out', label: 'Stok Dışı', class: 'danger' };
    if (available <= getEffectiveMin(stock)) return { status: 'low', label: 'Düşük Stok', class: 'warning' };
    return { status: 'normal', label: 'Normal', class: 'success' };
  };

  const totalTransfers =
    typeof transferTotalCount === 'number' && transferTotalCount > 0 ? transferTotalCount : transfers.length;
  const warehouseTransferCount = getTransferTypeCount('WAREHOUSE');
  const customerTransferCount = getTransferTypeCount('CUSTOMER_DELIVERY');

  const showStockTable = !showTransferHistory && !shortageView;
  const shortageTabs = [
    { view: 'supply', label: 'Tedarik Edilecek', color: 'warning', list: shortages.supply },
    { view: 'negative', label: 'Eksi Stok', color: 'danger', list: shortages.negative },
  ];
  const shortageCount = ({ total, error: failed }) =>
    failed ? '?' : total === null ? '…' : total.toLocaleString('tr-TR');

  if (loading) {
    return (
      <div className="text-center">
        <div className="spinner-border" role="status">
          <span className="visually-hidden">Yükleniyor...</span>
        </div>
      </div>
    );
  }

  if (error) {
    return (
      <div className="alert alert-danger" role="alert">
        {error}
      </div>
    );
  }

  return (
    <div>
      <style>{`
        .stock-page-header {
          gap: 1.5rem;
        }
        .stock-page-header h2 {
          font-weight: 600;
          letter-spacing: -0.02em;
        }
        .stock-page-header p {
          color: #94a3b8;
          margin: 0;
        }
        .stock-page-actions {
          display: flex;
          flex-wrap: wrap;
          gap: 0.75rem;
        }
        @media (max-width: 1155px) {
          .stock-page-actions .btn {
            width: 100%;
          }
        }
        .table-actions {
          white-space: nowrap;
        }
        .table-actions .btn-group {
          gap: 0.125rem;
        }
        .table-actions .btn {
          min-width: 28px;
          padding: 0.25rem 0.375rem;
          font-size: 0.75rem;
          display: flex;
          align-items: center;
          justify-content: center;
        }
        .table-actions .btn i {
          margin: 0;
          line-height: 1;
        }
        @media (max-width: 1400px) {
          .table-actions .btn {
            min-width: 26px;
            padding: 0.2rem 0.3rem;
            font-size: 0.7rem;
          }
        }
        @media (max-width: 1200px) {
          .table-actions .btn {
            min-width: 24px;
            padding: 0.175rem 0.25rem;
            font-size: 0.65rem;
          }
        }
        .breakpoint-1155-desktop table {
          font-size: 0.9rem;
        }
        @media (max-width: 1400px) {
          .breakpoint-1155-desktop table {
            font-size: 0.85rem;
          }
        }
        @media (max-width: 1200px) {
          .breakpoint-1155-desktop table {
            font-size: 0.8rem;
          }
        }
      `}</style>
      <div className="stock-page-header d-flex flex-column flex-lg-row align-items-lg-center justify-content-between mb-4">
        <div>
          <h2 className="mb-1">
            <i className="fas fa-boxes me-2"></i>
            Stok Yönetimi
          </h2>
          <p>Depo stoklarını yönet, transferleri takip et ve onay süreçlerini kontrol et.</p>
        </div>
        <div className="stock-page-actions w-100 w-lg-auto justify-content-lg-end">
          {isAdmin ? (
            <div className="d-flex flex-wrap gap-2 justify-content-lg-end w-100">
              <button
                className="btn btn-outline-success"
                onClick={async () => {
                  try {
                    const res = await axios.get('/api/stock-imports/template', { responseType: 'blob' });
                    const url = window.URL.createObjectURL(new Blob([res.data]));
                    const link = document.createElement('a');
                    link.href = url;
                    link.setAttribute('download', 'stok_sablon.xlsx');
                    document.body.appendChild(link);
                    link.click();
                    link.remove();
                    window.URL.revokeObjectURL(url);
                  } catch (e) {
                    setError('Excel şablonu indirilirken hata oluştu');
                  }
                }}
              >
                <i className="fas fa-download me-2"></i>
                Excel Şablonunu İndir
              </button>
              <button
                className="btn btn-outline-primary"
                onClick={() => {
                  setExcelResult(null);
                  setExcelFile(null);
                  setExcelWarehouseId(null);
                  setShowExcelModal(true);
                }}
              >
                <i className="fas fa-file-import me-2"></i>
                Excel'den Yükle
              </button>
              <button
                className="btn btn-warning position-relative"
                onClick={() => {
                  setApprovalModalTab('stock');
                  setShowApprovalModal(true);
                }}
                title="Stok talep onayları"
                style={{ zIndex: 1 }}
              >
                <i className="fas fa-tasks me-2"></i>
                Talepler
                {pendingRequestsCount > 0 && (
                  <span
                    className="position-absolute top-0 start-100 translate-middle badge rounded-pill bg-danger"
                    style={{ zIndex: 10 }}
                  >
                    {pendingRequestsCount}
                    <span className="visually-hidden">bekleyen talepler</span>
                  </span>
                )}
              </button>
              {canTransfer && (
                <button
                  className="btn btn-primary"
                  onClick={() => handleStockTransfer(null, role === 'STOCK_OUT')}
                  style={{ minWidth: 160 }}
                >
                  <i className="fas fa-play me-2"></i>
                  Transfer Başlat
                </button>
              )}
              {/* Kendi düğmesi. Açılır menünün içindeyken günlük bir işlem iki tıka ve bir
                  keşfe bağlıydı; bu ekranda depodan mal çıkarmanın iki yolundan biri ve
                  diğeriyle aynı görünürlüğü hak ediyor.

                  Yönetici ve stok çıkış rolü görüyor: kâğıt, mal binadan çıkarken tezgâhta
                  imzalanıyor ve bunu yapan kişi çoğunlukla depo görevlisi. Stok giriş rolü
                  görmüyor; sunucu da aynı iki rolü kabul ediyor (service-handover uç noktası),
                  burası yalnızca aynı kuralın ekrandaki karşılığı. */}
              {(role === 'ADMIN' || role === 'STOCK_OUT') && (
                <button
                  className="btn btn-outline-primary"
                  onClick={() => setShowHandoverModal(true)}
                  title="Mal servise teslim ediliyor, taşıyıcı henüz belli değil. Stoktan düşer, tek nüshalık makbuz basar."
                  /* title tek başına bırakılınca tarayıcı düğmenin erişilebilir adını ondan
                     türetiyor: ekran okuyucu ve sesle kontrol "Depo Çıkış Makbuzu" yerine
                     tüm açıklamayı okuyor. Görünen etiket ile duyulan etiket aynı olmalı. */
                  aria-label="Depo Çıkış Makbuzu"
                  style={{ minWidth: 190 }}
                >
                  <i className="fas fa-file-export me-2"></i>
                  Depo Çıkış Makbuzu
                </button>
              )}
              <button className="btn btn-outline-primary" onClick={handleCreateStock}>
                <i className="fas fa-plus me-2"></i>
                Yeni Stok / Stok Ekle
              </button>
              <button className="btn btn-outline-danger" onClick={() => setShowStockRemoveSearch(true)}>
                <i className="fas fa-minus me-2"></i>
                Stok Çıkar (Ara)
              </button>
              {showStockTable && (
                <button className="btn btn-info text-white" onClick={handleExportToExcel}>
                  <i className="fas fa-file-excel me-2"></i>
                  Excel'e Aktar
                </button>
              )}
              <button className="btn btn-success" onClick={handleShowTransferHistory}>
                <i className={`fas fa-${showTransferHistory ? 'cubes' : 'exchange-alt'} me-2`}></i>
                {showTransferHistory ? 'Stok Listesi' : 'Transfer Geçmişi'}
              </button>
            </div>
          ) : (
            <div className="d-flex flex-column flex-lg-row align-items-lg-center gap-2 w-100">
              <div className="alert alert-info mb-0 py-2 px-3 flex-grow-1">
                <i className="fas fa-info-circle me-2"></i>
                <span>
                  {role === 'STOCK_IN' &&
                    'Stok ekleme talepleri oluşturabilir, müşteri sevkiyat transferlerinizi görüntüleyebilirsiniz.'}
                  {role === 'STOCK_OUT' &&
                    'Stok çıkarma talepleri oluşturabilir, müşteri sevkiyat transferlerinizi görüntüleyebilirsiniz.'}
                </span>
              </div>
              {!shortageView && (
                <div className="d-flex justify-content-between align-items-center px-3 py-2 flex-wrap gap-2">
                  <small className="text-muted">
                    Gösterilen kayıt: {stocks.length}/
                    {typeof totalStockCount === 'number' && totalStockCount > 0
                      ? totalStockCount
                      : stocks.length}
                  </small>
                  <PaginationControls
                    page={stockPage}
                    totalPages={stockTotalPages}
                    onPageChange={handleStockPageChange}
                  />
                </div>
              )}
              <div className="d-flex flex-wrap gap-2 justify-content-lg-end">
                {role === 'STOCK_IN' && (
                  <button className="btn btn-outline-primary" onClick={handleCreateStockRequest}>
                    <i className="fas fa-plus me-2"></i>
                    Yeni Stok / Stok Ekle (Talep)
                  </button>
                )}
                {canTransfer && (
                  <button
                    className="btn btn-primary"
                    onClick={() => handleStockTransfer(null, role === 'STOCK_OUT')}
                    style={{ minWidth: 160 }}
                  >
                    <i className="fas fa-play me-2"></i>
                    Transfer Başlat
                  </button>
                )}
                {showStockTable && (
                  <button className="btn btn-info text-white" onClick={handleExportToExcel}>
                    <i className="fas fa-file-excel me-2"></i>
                    Excel'e Aktar
                  </button>
                )}
                <button className="btn btn-success" onClick={handleShowTransferHistory}>
                  <i className={`fas fa-${showTransferHistory ? 'cubes' : 'exchange-alt'} me-2`}></i>
                  {showTransferHistory ? 'Stok Listesi' : 'Transferlerim'}
                </button>
                <button className="btn btn-outline-primary" onClick={() => setShowMyRequestsModal(true)}>
                  <i className="fas fa-clipboard-list me-2"></i>
                  Taleplerim
                </button>
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Filters Bar - Only show when not in transfer history mode */}
      {showStockTable && (
        <StockFiltersBar
          searchTerm={searchTerm}
          setSearchTerm={setSearchTerm}
          selectedWarehouseIds={selectedWarehouseIds}
          setSelectedWarehouseIds={setSelectedWarehouseIds}
          selectedWarehouseById={selectedWarehouseById}
          setSelectedWarehouseById={setSelectedWarehouseById}
          brandId={brandId}
          setBrandId={setBrandId}
          brandOpt={brandOpt}
          setBrandOpt={setBrandOpt}
          colorId={colorId}
          setColorId={setColorId}
          colorOpt={colorOpt}
          setColorOpt={setColorOpt}
          categories={categories}
          subcategories={subcategories}
          setSubcategories={setSubcategories}
          selectedCategory={selectedCategory}
          setSelectedCategory={setSelectedCategory}
          selectedSubcategory={selectedSubcategory}
          setSelectedSubcategory={setSelectedSubcategory}
          showReserved={showReserved}
          setShowReserved={setShowReserved}
          showConsigned={showConsigned}
          setShowConsigned={setShowConsigned}
          hideOutOfStock={hideOutOfStock}
          setHideOutOfStock={setHideOutOfStock}
          stockLastUpdatedFrom={stockLastUpdatedFrom}
          setStockLastUpdatedFrom={setStockLastUpdatedFrom}
          stockLastUpdatedTo={stockLastUpdatedTo}
          setStockLastUpdatedTo={setStockLastUpdatedTo}
          stockLastUpdatedFromTime={stockLastUpdatedFromTime}
          setStockLastUpdatedFromTime={setStockLastUpdatedFromTime}
          stockLastUpdatedToTime={stockLastUpdatedToTime}
          setStockLastUpdatedToTime={setStockLastUpdatedToTime}
          stockIrsaliyeNo={stockIrsaliyeNo}
          setStockIrsaliyeNo={setStockIrsaliyeNo}
          stockIrsaliyeDateFrom={stockIrsaliyeDateFrom}
          setStockIrsaliyeDateFrom={setStockIrsaliyeDateFrom}
          stockIrsaliyeDateTo={stockIrsaliyeDateTo}
          setStockIrsaliyeDateTo={setStockIrsaliyeDateTo}
          getWarehouseById={getWarehouseById}
        />
      )}

      {successToast.show && (
        <div className="toast-container position-fixed top-0 end-0 p-3" style={{ zIndex: 4000 }}>
          <div className="toast show text-bg-success border-0 shadow" role="alert">
            <div className="d-flex align-items-center">
              <div className="toast-body">
                <i className="fas fa-check-circle me-2"></i>
                {successToast.message}
              </div>
              <button
                type="button"
                className="btn-close btn-close-white me-2 m-auto"
                onClick={() => setSuccessToast({ show: false, message: '' })}
              ></button>
            </div>
          </div>
        </div>
      )}

      {/* Filter Tabs */}
      {!showTransferHistory && (
        <div className="d-flex align-items-center justify-content-between flex-wrap gap-3 mb-4">
          <div className="btn-group" role="group">
            <input
              type="radio"
              className="btn-check"
              name="filter"
              id="all"
              value="all"
              checked={showStockTable && filter === 'all'}
              onChange={selectStockFilter}
            />
            <label className="btn btn-outline-primary" htmlFor="all">
              Tüm Stok ({safeAllCount})
            </label>

            <input
              type="radio"
              className="btn-check"
              name="filter"
              id="low-stock"
              value="low-stock"
              checked={showStockTable && filter === 'low-stock'}
              onChange={selectStockFilter}
            />
            <label className="btn btn-outline-warning" htmlFor="low-stock">
              Düşük Stok ({safeLowCount})
            </label>

            <input
              type="radio"
              className="btn-check"
              name="filter"
              id="out-of-stock"
              value="out-of-stock"
              checked={showStockTable && filter === 'out-of-stock'}
              onChange={selectStockFilter}
            />
            <label className="btn btn-outline-danger" htmlFor="out-of-stock">
              Stok Dışı ({safeOutCount})
            </label>
          </div>
          <div className="btn-group" role="group" aria-label="Eksik listeleri">
            {shortageTabs.map(({ view, label, color, list }) => (
              <React.Fragment key={view}>
                <input
                  type="radio"
                  className="btn-check"
                  name="filter"
                  id={`shortage-${view}`}
                  value={view}
                  checked={shortageView === view}
                  onChange={selectShortageView}
                />
                <label className={`btn btn-outline-${color}`} htmlFor={`shortage-${view}`}>
                  {`${label} (${shortageCount(list)})`}
                </label>
              </React.Fragment>
            ))}
          </div>
          {showStockTable && (
            <div className="d-flex align-items-center gap-2">
              <span className="text-muted small">Toplam Stok Miktarı</span>
              <span className="badge bg-primary rounded-pill px-3 py-2 fs-6">
                {totalQuantity.toLocaleString('tr-TR')}
              </span>
            </div>
          )}
        </div>
      )}

      {!showTransferHistory && shortageView && (
        <StockShortagePanel
          view={shortageView}
          list={shortages[shortageView]}
          onPageChange={shortages[shortageView].load}
          onRetry={() => shortages[shortageView].load()}
          onOpenShipment={openTransferById}
          onAddStock={isAdmin || role === 'STOCK_IN' ? handleQuickAdd : undefined}
          onShowMovements={
            isAdmin
              ? (stockId) => setAuditModal({ show: true, entityType: 'Stock', entityId: stockId })
              : undefined
          }
        />
      )}

      {showExcelModal && (
        <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(0,0,0,0.5)' }}>
          <div className="modal-dialog">
            <div className="modal-content">
              <div className="modal-header">
                <h5 className="modal-title">Excel'den Stok Yükle</h5>
                <button type="button" className="btn-close" onClick={() => setShowExcelModal(false)}></button>
              </div>
              <div className="modal-body">
                <div className="mb-3">
                  <label className="form-label">Depo Seç</label>
                  <select
                    className="form-select"
                    value={excelWarehouseId || ''}
                    onChange={(e) => setExcelWarehouseId(e.target.value ? parseInt(e.target.value) : null)}
                  >
                    <option value="">Depo seçiniz...</option>
                    {warehouses.map((w) => (
                      <option key={w.id} value={w.id}>
                        {w.name}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="mb-3">
                  <label className="form-label">Excel Dosyası (.xlsx)</label>
                  <input
                    type="file"
                    accept=".xlsx"
                    className="form-control"
                    onChange={(e) =>
                      setExcelFile(e.target.files && e.target.files[0] ? e.target.files[0] : null)
                    }
                  />
                </div>
                {excelResult && (
                  <div
                    className={`alert alert-${excelResult.status === 'SUCCESS' || excelResult.status === 'BAŞARILI' ? 'success' : excelResult.status === 'FAILED' || excelResult.status === 'BAŞARISIZ' ? 'danger' : 'warning'}`}
                  >
                    <div className="fw-bold mb-1">
                      {excelResult.status === 'SUCCESS' || excelResult.status === 'BAŞARILI'
                        ? 'Aktarım başarılı'
                        : excelResult.status === 'FAILED' || excelResult.status === 'BAŞARISIZ'
                          ? 'Aktarım başarısız'
                          : 'Kısmen başarılı'}
                    </div>
                    <div>Satır: {excelResult.totalRows ?? '-'}</div>
                    <div>Ürün (Yeni): {excelResult.createdProducts ?? 0}</div>
                    <div>
                      Stok (Yeni/Güncellenen): {excelResult.createdStocks ?? 0} /{' '}
                      {excelResult.updatedStocks ?? 0}
                    </div>
                    {excelResult.errorMessage && (
                      <div className="mt-2 text-danger small">Hata: {excelResult.errorMessage}</div>
                    )}
                  </div>
                )}
              </div>
              <div className="modal-footer">
                <button
                  type="button"
                  className="btn btn-secondary"
                  onClick={() => setShowExcelModal(false)}
                  disabled={excelUploading}
                >
                  Kapat
                </button>
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={!excelWarehouseId || !excelFile || excelUploading}
                  onClick={async () => {
                    try {
                      setExcelUploading(true);
                      setExcelResult(null);

                      // Dosya validasyonu
                      if (!excelFile) {
                        showToast('Lütfen bir Excel dosyası seçin.', 'error');
                        setExcelUploading(false);
                        return;
                      }

                      // File extension check
                      const fileName = excelFile.name.toLowerCase();
                      if (!fileName.endsWith('.xlsx') && !fileName.endsWith('.xls')) {
                        showToast(
                          'Sadece Excel dosyaları (.xlsx veya .xls) yüklenebilir. Lütfen doğru formatta bir dosya seçin.',
                          'error'
                        );
                        setExcelUploading(false);
                        return;
                      }

                      // File size check (50MB limit)
                      const maxSize = 50 * 1024 * 1024; // 50MB
                      if (excelFile.size > maxSize) {
                        showToast(
                          "Dosya boyutu çok büyük. Maksimum dosya boyutu 50MB'dır. Lütfen daha küçük bir dosya yükleyin veya dosyanızdaki satır sayısını azaltın.",
                          'error'
                        );
                        setExcelUploading(false);
                        return;
                      }

                      const form = new FormData();
                      form.append('warehouseId', String(excelWarehouseId));
                      form.append('file', excelFile);
                      const res = await axios.post('/api/stock-imports/upload', form, {
                        headers: { 'Content-Type': 'multipart/form-data' },
                        timeout: 300000, // 5 dakika timeout
                      });
                      setExcelResult(res.data);
                      if (res.data?.failedRows || res.data?.failedRowsJson) {
                        showMissingFieldsToast(res.data.failedRows || res.data.failedRowsJson);
                      }

                      // Refresh all data after a successful upload
                      if (
                        res.data &&
                        (res.data.status === 'BAŞARILI' ||
                          res.data.status === 'SUCCESS' ||
                          res.data.status === 'KISMEN' ||
                          res.data.status === 'PARTIAL')
                      ) {
                        await Promise.all([fetchAllData(), fetchStocks(0)]);
                        if (res.data.status === 'BAŞARILI' || res.data.status === 'SUCCESS') {
                          showToast('Excel dosyası başarıyla yüklendi ve stoklar aktarıldı.', 'success');
                        } else if (res.data.status === 'KISMEN' || res.data.status === 'PARTIAL') {
                          showToast(
                            `Excel dosyası kısmen yüklendi. Bazı satırlar atlandı. Detaylar için sonuçları kontrol edin.`,
                            'warning'
                          );
                        }
                      } else if (
                        res.data &&
                        (res.data.status === 'BAŞARISIZ' || res.data.status === 'FAILED')
                      ) {
                        const errorMsg = res.data.errorMessage || 'Yükleme başarısız oldu.';
                        showToast(`Excel yükleme başarısız: ${errorMsg}`, 'error');
                      }
                    } catch (e) {
                      const errorMessage = getExcelUploadErrorMessage(e);
                      const data = e?.response?.data;
                      if (data && (data.failedRows || data.failedRowsJson)) {
                        showMissingFieldsToast(data.failedRows || data.failedRowsJson);
                      }
                      const errorMsg =
                        typeof data === 'string' ? data : data?.message || data?.error || errorMessage;
                      setExcelResult({ status: 'FAILED', errorMessage: errorMsg });
                      // Show a detailed error message via a toast notification
                      showToast(errorMessage, 'error');
                    } finally {
                      setExcelUploading(false);
                    }
                  }}
                >
                  {excelUploading ? (
                    <>
                      <span
                        className="spinner-border spinner-border-sm me-2"
                        role="status"
                        aria-hidden="true"
                      ></span>
                      Yükleniyor...
                    </>
                  ) : (
                    <>
                      <i className="fas fa-upload me-2"></i>
                      Yükle
                    </>
                  )}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
      {showStockTable && stocks.length > 0 && (
        <div className="mobile-selection-toolbar d-lg-none mb-3">
          <div className="d-flex flex-wrap justify-content-between align-items-center gap-2">
            <div className="fw-semibold">Seçili stok: {selectedStockCount}</div>
            <div className="d-flex flex-wrap gap-2">
              <button
                type="button"
                className="btn btn-sm btn-outline-primary"
                onClick={toggleSelectAllVisible}
              >
                {areAllVisibleSelected ? 'Seçimi Kaldır' : 'Tümünü Seç'}
              </button>
              {selectedStockCount > 0 && (
                <>
                  <button
                    type="button"
                    className="btn btn-sm btn-outline-secondary"
                    onClick={clearSelectedStocks}
                  >
                    Seçimi Temizle
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    onClick={() => handleBatchDeleteStocks([...selectedStocks])}
                  >
                    Seçilileri Sil
                  </button>
                </>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Stock Table */}
      {showStockTable && (
        <div className="card">
          <div className="card-body">
            <div className="d-flex justify-content-end align-items-center mb-2 gap-2 flex-wrap">
              <div className="page-size-control d-flex align-items-center flex-wrap">
                <span className="form-label mb-0 small text-muted">Sayfa Boyutu</span>
                <select
                  className="form-select form-select-sm page-size-select"
                  value={stockPageSize}
                  onChange={handleStockPageSizeChange}
                >
                  {PAGE_SIZE_OPTIONS.map((size) => (
                    <option key={`stock-page-${size}`} value={size}>
                      {size}
                    </option>
                  ))}
                </select>
              </div>
            </div>
            {selectedStockCount > 0 && (
              <div className="alert alert-warning d-flex justify-content-between align-items-center flex-wrap gap-2 mb-3">
                <div className="fw-semibold">
                  <i className="fas fa-check-square me-2"></i>
                  {selectedStockCount} stok seçildi
                </div>
                <div className="d-flex gap-2 flex-wrap">
                  <button
                    type="button"
                    className="btn btn-sm btn-outline-secondary"
                    onClick={clearSelectedStocks}
                  >
                    Seçimi Temizle
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    onClick={() => handleBatchDeleteStocks([...selectedStocks])}
                  >
                    <i className="fas fa-trash me-1"></i>
                    Seçilileri Sil
                  </button>
                </div>
              </div>
            )}
            {/* Desktop Table View */}
            <div
              className="breakpoint-1155-desktop table-responsive"
              style={{ transition: 'opacity 0.3s ease-in-out' }}
            >
              <table
                className="table table-striped table-hover"
                style={{ transition: 'opacity 0.3s ease-in-out' }}
              >
                <thead>
                  <tr>
                    <th className="text-center" style={{ width: '40px' }}>
                      <div className="form-check mb-0">
                        <input
                          className="form-check-input"
                          type="checkbox"
                          checked={areAllVisibleSelected}
                          onChange={toggleSelectAllVisible}
                          disabled={stocks.length === 0}
                          aria-label="Tümünü seç"
                        />
                      </div>
                    </th>
                    <th>Depo</th>
                    <th>Ürün</th>
                    <th className="d-none d-md-table-cell">Stok Kodu</th>
                    <th>Miktar</th>
                    <th className="d-none d-lg-table-cell">Kullanılabilir</th>
                    {/* Rezerve, Emanet ve Min. Stok xxl'e (≥1400px) taşındı, xl'e (≥1200px)
                        değil. 14" dizüstülerin çoğu 1200-1399 aralığında ve orada on üç
                        sütun sığmıyordu: tablo yana kayıyor, İşlemler düğmeleri ekranın
                        dışında kalıyordu. Bu üçü en az bakılanlar — çoğu depoda hepsi sıfır
                        — ve zaten kaydırmadan görülemiyorlardı. 1400px üstü hiç değişmedi,
                        1155px altı da değişmedi (orada kart görünümü devreye giriyor). */}
                    <th className="d-none d-xxl-table-cell">İleri Teslim Satış</th>
                    <th className="d-none d-xxl-table-cell">Emanet</th>
                    <th className="d-none d-md-table-cell" style={{ minWidth: '120px' }}>
                      Müşteri
                    </th>
                    <th className="d-none d-xxl-table-cell">Min. Stok</th>
                    <th>Durum</th>
                    <th className="text-center d-none d-md-table-cell">
                      <button
                        type="button"
                        className="btn btn-link p-0 text-decoration-none"
                        onClick={() => {
                          if (stockSortBy === 'lastUpdated') {
                            setStockSortDir(stockSortDir === 'asc' ? 'desc' : 'asc');
                          } else {
                            setStockSortBy('lastUpdated');
                            setStockSortDir('desc');
                          }
                        }}
                        title={`Son Güncelleme göre sırala (${stockSortBy === 'lastUpdated' ? (stockSortDir === 'asc' ? 'Artan' : 'Azalan') : 'Kapalı'})`}
                      >
                        Son Güncelleme
                        <i
                          className={`fas ms-1 ${stockSortBy === 'lastUpdated' ? (stockSortDir === 'asc' ? 'fa-sort-up' : 'fa-sort-down') : 'fa-sort'}`}
                          aria-hidden="true"
                        ></i>
                      </button>
                    </th>
                    <th className="table-actions text-center" style={{ minWidth: '140px' }}>
                      İşlemler
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {stocks.map((stock) => {
                    // Use product from stock directly (it comes from backend with name and sku)
                    // stock.product already contains name and sku from backend
                    const productName = stock.product?.name || getProductById(stock.product?.id)?.name;
                    const productSku = stock.product?.sku || getProductById(stock.product?.id)?.sku;
                    const warehouse = stock.warehouse || getWarehouseById(stock.warehouse?.id);
                    const stockStatus = getStockStatus(stock);
                    // Try to get category from product if available, otherwise use getProductById
                    const productWithCategory = getProductById(stock.product?.id);
                    const categoryPath = productWithCategory?.category
                      ? `${productWithCategory.category.parentName ? productWithCategory.category.parentName + ' > ' : ''}${productWithCategory.category.name}`
                      : null;
                    const isSelected = selectedStocks.includes(stock.id);

                    return (
                      <tr
                        key={stock.id}
                        id={`stock-${stock.id}`}
                        className={`${isSelected ? 'table-active' : ''} ${highlightedStockId === stock.id ? 'stock-highlighted' : ''}`}
                      >
                        <td className="text-center align-middle">
                          <div className="form-check mb-0">
                            <input
                              className="form-check-input"
                              type="checkbox"
                              checked={isSelected}
                              onChange={() => toggleStockSelection(stock.id)}
                              aria-label="Stok seç"
                            />
                          </div>
                        </td>
                        <td>{warehouse?.name || '-'}</td>
                        <td>
                          <div className="fw-semibold">{productName || '-'}</div>
                          <small className="text-muted d-md-none">{productSku || '-'}</small>
                          {stock.customerName && (
                            <small
                              className="badge bg-info bg-opacity-10 text-info border border-info d-lg-none mt-1 d-inline-block"
                              title={stock.customerName}
                              style={{ fontSize: '0.7rem' }}
                            >
                              <i className="fas fa-user me-1"></i>
                              {stock.customerName}
                            </small>
                          )}
                          {categoryPath && (
                            <small className="text-muted d-block">
                              <i className="fas fa-tag me-1"></i>
                              {categoryPath}
                            </small>
                          )}
                          {stock.irsaliyeNo && (
                            <small
                              className="badge bg-primary bg-opacity-10 text-primary border border-primary border-opacity-25 mt-1 d-inline-block"
                              style={{ fontSize: '0.7rem' }}
                              title={`İrsaliye No: ${stock.irsaliyeNo}${stock.irsaliyeDate ? ` — ${formatIsoDateTr(stock.irsaliyeDate)}` : ''}`}
                            >
                              <i className="fas fa-file-invoice me-1"></i>
                              {stock.irsaliyeNo}
                              {stock.irsaliyeDate && (
                                <span className="ms-1 opacity-75">{formatIsoDateTr(stock.irsaliyeDate)}</span>
                              )}
                            </small>
                          )}
                          {stock.additionNote && (
                            <div
                              className="text-muted fst-italic d-block mt-1"
                              style={{
                                maxHeight: '60px',
                                overflowY: 'auto',
                                overflowX: 'hidden',
                                wordWrap: 'break-word',
                                fontSize: '0.875rem',
                                lineHeight: '1.4',
                                paddingRight: '4px',
                              }}
                              title={stock.additionNote}
                            >
                              <i className="fas fa-sticky-note me-1"></i>
                              {stock.additionNote}
                            </div>
                          )}
                        </td>
                        <td className="d-none d-md-table-cell">{productSku || '-'}</td>
                        <td>
                          <span className="fw-bold">{stock.quantity}</span>
                          <small className="text-muted d-lg-none d-block">
                            Kullanılabilir:{' '}
                            <span
                              className={
                                stock.availableQuantity < getEffectiveMin(stock)
                                  ? 'text-danger'
                                  : 'text-success'
                              }
                            >
                              {stock.availableQuantity}
                            </span>
                          </small>
                          {/* Rezerve sütunu xxl altında gizli; dökümü oradan da açılabilsin. */}
                          {stock.reservedQuantity > 0 && (
                            <small className="text-muted text-nowrap d-block d-xxl-none">
                              İleri Teslim Satış:{' '}
                              <ReservedCount stock={stock} onShow={setReservationStock} icon={false} />
                            </small>
                          )}
                        </td>
                        <td className="d-none d-lg-table-cell">
                          <span
                            className={
                              stock.availableQuantity < getEffectiveMin(stock)
                                ? 'text-danger'
                                : 'text-success'
                            }
                          >
                            {stock.availableQuantity}
                          </span>
                        </td>
                        <td className="d-none d-xxl-table-cell">
                          <ReservedCount stock={stock} onShow={setReservationStock} />
                        </td>
                        <td className="d-none d-xxl-table-cell">{stock.consignedQuantity || 0}</td>
                        <td className="d-none d-md-table-cell">
                          {stock.customerName ? (
                            <div style={{ maxWidth: '150px' }}>
                              <span
                                className="badge bg-info bg-opacity-10 text-info border border-info mb-1 d-block"
                                title={
                                  stock.customerName +
                                  (stock.customerPhone
                                    ? `\nTel: ${formatPhoneForDisplay(stock.customerPhone)}`
                                    : '')
                                }
                                style={{
                                  fontSize: '0.75rem',
                                  whiteSpace: 'normal',
                                  wordWrap: 'break-word',
                                  lineHeight: '1.3',
                                }}
                              >
                                <i className="fas fa-user me-1"></i>
                                {stock.customerName}
                              </span>
                              {stock.customerPhone && (
                                <small
                                  className="text-muted d-block"
                                  style={{ fontSize: '0.7rem', whiteSpace: 'normal', wordWrap: 'break-word' }}
                                  title={formatPhoneForDisplay(stock.customerPhone)}
                                >
                                  <i className="fas fa-phone me-1"></i>
                                  {formatPhoneForDisplay(stock.customerPhone)}
                                </small>
                              )}
                            </div>
                          ) : (
                            <span className="text-muted">-</span>
                          )}
                        </td>
                        <td className="d-none d-xxl-table-cell">{stock.minStockLevel}</td>
                        <td>
                          <span className={`badge bg-${stockStatus.class}`}>{stockStatus.label}</span>
                        </td>
                        <td className="d-none d-md-table-cell">
                          <div className="text-nowrap text-center">
                            {formatDateInTurkeyTimezone(stock.lastUpdated, {
                              year: 'numeric',
                              month: '2-digit',
                              day: '2-digit',
                            })}
                          </div>
                          <small className="text-muted text-nowrap d-block text-center">
                            {formatDateInTurkeyTimezone(stock.lastUpdated, {
                              hour: '2-digit',
                              minute: '2-digit',
                            })}
                          </small>
                        </td>
                        <td className="table-actions">
                          <div className="btn-group btn-group-sm" role="group" style={{ flexWrap: 'nowrap' }}>
                            {(role === 'ADMIN' || role === 'STOCK_IN') && (
                              <button
                                className="btn btn-sm btn-success"
                                onClick={() => handleQuickAdd(stock)}
                                title="Hızlı Stok Ekle"
                                style={{ padding: '0.25rem 0.375rem', fontSize: '0.75rem' }}
                              >
                                <i className="fas fa-plus"></i>
                              </button>
                            )}
                            {(role === 'ADMIN' || role === 'STOCK_OUT') && (
                              <button
                                className="btn btn-sm btn-danger"
                                onClick={() => handleQuickRemove(stock)}
                                title="Hızlı Stok Çıkar"
                                style={{ padding: '0.25rem 0.375rem', fontSize: '0.75rem' }}
                              >
                                <i className="fas fa-minus"></i>
                              </button>
                            )}
                            <button
                              className="btn btn-sm btn-outline-primary"
                              onClick={() => handleStockSettings(stock)}
                              title={role === 'ADMIN' ? 'Ayarlar (Emanet, Min Stok)' : 'Stok Detayları'}
                              style={{ padding: '0.25rem 0.375rem', fontSize: '0.75rem' }}
                            >
                              <i className="fas fa-cog"></i>
                            </button>
                            {canTransfer && (
                              <button
                                className="btn btn-sm btn-outline-success d-none d-lg-inline-flex"
                                onClick={() => handleStockTransfer(stock, role === 'STOCK_OUT')}
                                title="Transfer Yap"
                                style={{ padding: '0.25rem 0.375rem', fontSize: '0.75rem' }}
                              >
                                <i className="fas fa-exchange-alt"></i>
                              </button>
                            )}
                            {role === 'ADMIN' && (
                              <>
                                <button
                                  className="btn btn-sm btn-outline-danger d-none d-xl-inline-flex"
                                  onClick={() => handleDeleteStock(stock.id)}
                                  title="Stok Kaydını Sil"
                                  style={{ padding: '0.25rem 0.375rem', fontSize: '0.75rem' }}
                                >
                                  <i className="fas fa-trash"></i>
                                </button>
                                <button
                                  className="btn btn-sm btn-outline-secondary d-none d-xl-inline-flex"
                                  onClick={() =>
                                    setAuditModal({ show: true, entityType: 'Stock', entityId: stock.id })
                                  }
                                  title="Hareket Geçmişi"
                                  style={{ padding: '0.25rem 0.375rem', fontSize: '0.75rem' }}
                                >
                                  <i className="fas fa-history"></i>
                                </button>
                              </>
                            )}
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            {/* Mobile Card View */}
            <div className="breakpoint-1155-mobile" style={{ transition: 'opacity 0.3s ease-in-out' }}>
              <div className="d-flex flex-column gap-3" style={{ transition: 'opacity 0.3s ease-in-out' }}>
                {stocks.map((stock) => {
                  const productName = stock.product?.name || getProductById(stock.product?.id)?.name;
                  const productSku = stock.product?.sku || getProductById(stock.product?.id)?.sku;
                  const warehouse = stock.warehouse || getWarehouseById(stock.warehouse?.id);
                  const stockStatus = getStockStatus(stock);
                  const productWithCategory = getProductById(stock.product?.id);
                  const categoryPath = productWithCategory?.category
                    ? `${productWithCategory.category.parentName ? productWithCategory.category.parentName + ' > ' : ''}${productWithCategory.category.name}`
                    : null;
                  const isSelected = selectedStocks.includes(stock.id);
                  const availableIsLow = stock.availableQuantity < getEffectiveMin(stock);

                  return (
                    <div
                      key={stock.id}
                      id={`stock-${stock.id}`}
                      className={`stock-mobile-card card border-0 shadow-sm ${isSelected ? 'is-selected' : ''} ${highlightedStockId === stock.id ? 'stock-highlighted' : ''}`}
                    >
                      <div className="card-body p-3">
                        <div className="stock-mobile-card__header mb-3">
                          <div className="flex-grow-1">
                            <div className="stock-mobile-card__warehouse">{warehouse?.name || '-'}</div>
                            <div className="stock-mobile-card__title">{productName || '-'}</div>
                          </div>
                          <div className="d-flex align-items-center gap-2 flex-nowrap">
                            {isAdmin && (
                              <label className="mobile-card-checkbox-wrapper mb-0">
                                <input
                                  className="mobile-card-checkbox"
                                  type="checkbox"
                                  checked={isSelected}
                                  onChange={() => toggleStockSelection(stock.id)}
                                  aria-label="Stok seç"
                                />
                              </label>
                            )}
                            <span className={`mobile-chip badge bg-${stockStatus.class}`}>
                              {stockStatus.label}
                            </span>
                          </div>
                        </div>

                        <div className="stock-mobile-card__tags">
                          <div className="stock-mobile-card__tags-left">
                            <span className="mobile-chip">
                              <i className="fas fa-barcode me-1"></i>
                              {productSku || '-'}
                            </span>
                            {categoryPath && (
                              <span className="mobile-chip bg-info bg-opacity-10 text-info border border-info">
                                <i className="fas fa-tag me-1"></i>
                                {categoryPath.length > 24
                                  ? `${categoryPath.substring(0, 24)}…`
                                  : categoryPath}
                              </span>
                            )}
                          </div>
                          <div className="stock-mobile-card__tags-right">
                            {stock.customerName && (
                              <>
                                <span
                                  className="mobile-chip bg-info bg-opacity-10 text-info border border-info"
                                  title={stock.customerName}
                                  style={{ fontSize: '0.7rem' }}
                                >
                                  <i className="fas fa-user me-1"></i>
                                  {stock.customerName}
                                </span>
                                {stock.customerPhone && (
                                  <span
                                    className="mobile-chip bg-info bg-opacity-10 text-info border border-info"
                                    title={formatPhoneForDisplay(stock.customerPhone)}
                                    style={{ fontSize: '0.7rem' }}
                                  >
                                    <i className="fas fa-phone me-1"></i>
                                    {formatPhoneForDisplay(stock.customerPhone)}
                                  </span>
                                )}
                              </>
                            )}
                            {stock.irsaliyeNo && (
                              <span
                                className="mobile-chip bg-primary bg-opacity-10 text-primary border border-primary"
                                title={`İrsaliye No: ${stock.irsaliyeNo}`}
                                style={{ fontSize: '0.7rem' }}
                              >
                                <i className="fas fa-file-invoice me-1"></i>
                                {stock.irsaliyeNo}
                                {stock.irsaliyeDate && (
                                  <span className="ms-1 opacity-75">
                                    {formatIsoDateTr(stock.irsaliyeDate)}
                                  </span>
                                )}
                              </span>
                            )}
                            {stock.additionNote && (
                              <div className="mobile-chip mobile-chip-note" title={stock.additionNote}>
                                <i className="fas fa-sticky-note me-1"></i>
                                {stock.additionNote}
                              </div>
                            )}
                          </div>
                        </div>

                        <div className="row g-2 mb-2 mobile-stat-grid">
                          <div className="col-6">
                            <div className="mobile-stat-tile">
                              <div className="label">
                                <i className="fas fa-cubes me-1"></i>
                                Miktar
                              </div>
                              <div className="value">{stock.quantity}</div>
                            </div>
                          </div>
                          <div className="col-6">
                            <div
                              className={`mobile-stat-tile ${availableIsLow ? 'border-danger bg-danger bg-opacity-10' : ''}`}
                            >
                              <div className="label">
                                <i className="fas fa-check-circle me-1"></i>
                                Kullanılabilir
                              </div>
                              <div className={`value ${availableIsLow ? 'text-danger' : 'text-success'}`}>
                                {stock.availableQuantity}
                              </div>
                            </div>
                          </div>
                        </div>

                        <div className="row g-2 mb-3 mobile-stat-grid">
                          <div className="col-12">
                            <div className="mobile-stat-tile">
                              <div className="label">
                                <i className="fas fa-lock me-1"></i>
                                İleri Teslim Satış
                              </div>
                              <div className="value">
                                <ReservedCount stock={stock} onShow={setReservationStock} icon={false} />
                              </div>
                            </div>
                          </div>
                          <div className="col-6">
                            <div className="mobile-stat-tile">
                              <div className="label">
                                <i className="fas fa-handshake me-1"></i>
                                Emanet
                              </div>
                              <div className="value text-muted">{stock.consignedQuantity || 0}</div>
                            </div>
                          </div>
                          <div className="col-6">
                            <div className="mobile-stat-tile">
                              <div className="label">
                                <i className="fas fa-exclamation-triangle me-1"></i>
                                Min. Stok
                              </div>
                              <div className="value text-muted">{stock.minStockLevel || '-'}</div>
                            </div>
                          </div>
                        </div>

                        <div className="stock-mobile-card__footer">
                          <small className="text-muted text-center">
                            <i className="fas fa-clock me-1"></i>
                            {formatDateInTurkeyTimezone(stock.lastUpdated, {
                              year: 'numeric',
                              month: '2-digit',
                              day: '2-digit',
                              hour: '2-digit',
                              minute: '2-digit',
                            })}
                          </small>
                          <div className="stock-mobile-card__actions">
                            {(role === 'ADMIN' || role === 'STOCK_IN') && (
                              <button
                                className="btn btn-success mobile-action-btn"
                                onClick={() => handleQuickAdd(stock)}
                                title="Hızlı Stok Ekle"
                              >
                                <i className="fas fa-plus"></i>
                              </button>
                            )}
                            {(role === 'ADMIN' || role === 'STOCK_OUT') && (
                              <button
                                className="btn btn-danger mobile-action-btn"
                                onClick={() => handleQuickRemove(stock)}
                                title="Hızlı Stok Çıkar"
                              >
                                <i className="fas fa-minus"></i>
                              </button>
                            )}
                            <button
                              className="btn btn-outline-primary mobile-action-btn"
                              onClick={() => handleStockSettings(stock)}
                              title={role === 'ADMIN' ? 'Ayarlar' : 'Detaylar'}
                            >
                              <i className="fas fa-cog"></i>
                            </button>
                            {canTransfer && (
                              <button
                                className="btn btn-outline-success mobile-action-btn"
                                onClick={() => handleStockTransfer(stock, role === 'STOCK_OUT')}
                                title="Transfer"
                              >
                                <i className="fas fa-exchange-alt"></i>
                              </button>
                            )}
                            {role === 'ADMIN' && (
                              <>
                                <button
                                  className="btn btn-outline-danger mobile-action-btn"
                                  onClick={() => handleDeleteStock(stock.id)}
                                  title="Sil"
                                >
                                  <i className="fas fa-trash"></i>
                                </button>
                                <button
                                  className="btn btn-outline-secondary mobile-action-btn"
                                  onClick={() =>
                                    setAuditModal({ show: true, entityType: 'Stock', entityId: stock.id })
                                  }
                                  title="Geçmiş"
                                >
                                  <i className="fas fa-history"></i>
                                </button>
                              </>
                            )}
                          </div>
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>

            <div className="d-flex justify-content-between align-items-center mt-2 flex-wrap gap-2">
              <small className="text-muted">
                Gösterilen kayıt: {stocks.length}/{totalStockCount || stocks.length}
              </small>
              <PaginationControls
                page={stockPage}
                totalPages={stockTotalPages}
                onPageChange={handleStockPageChange}
              />
            </div>

            {stocks.length === 0 && (
              <div className="text-center py-4">
                <i className="fas fa-cubes fa-3x text-muted mb-3"></i>
                <h5 className="text-muted">
                  {filter === 'all' ? 'Henüz stok kaydı bulunmuyor' : `Bu kategoride stok kaydı bulunmuyor`}
                </h5>
                <p className="text-muted">
                  {filter === 'all'
                    ? 'İlk stok kaydını oluşturmak için "Yeni Stok / Stok Ekle" butonuna tıklayın.'
                    : 'Farklı filtre seçeneği deneyin.'}
                </p>
              </div>
            )}
          </div>
        </div>
      )}

      {/* Stock Form Modal */}
      {showForm && (
        <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(0,0,0,0.5)' }}>
          <div className="modal-dialog modal-xl" style={{ maxWidth: 'min(1400px, 96vw)' }}>
            <div className="modal-content">
              <div className="modal-header">
                <h5 className="modal-title">Yeni Stok / Stok Ekle</h5>
                <button type="button" className="btn-close" onClick={() => setShowForm(false)}></button>
              </div>
              <div className="modal-body">
                <StockForm
                  products={products}
                  warehouses={warehouses}
                  onSuccess={stockFormMode === 'request' ? undefined : handleFormSuccess}
                  onSubmit={stockFormMode === 'request' ? handleStockRequestSubmit : undefined}
                  onCancel={handleFormCancel}
                  onProductCreated={handleProductCreated}
                  disableProductCreate={stockFormMode === 'request'}
                  mode={stockFormMode}
                />
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Search-based stock removal: pick a stock, then reuse the quick-adjust (remove) modal */}
      {showStockRemoveSearch && (
        <StockRemoveSearchModal
          onSelect={(stock) => {
            setShowStockRemoveSearch(false);
            setQuickAdjustModal({ show: true, stock, type: 'remove' });
          }}
          onClose={() => setShowStockRemoveSearch(false)}
        />
      )}

      {/* Quick Stock Adjustment Modal */}
      {quickAdjustModal.show && quickAdjustModal.stock && (
        <QuickStockAdjustModal
          stock={quickAdjustModal.stock}
          type={quickAdjustModal.type}
          key={`${quickAdjustModal.type}-${quickAdjustModal.stock.id}`}
          onSuccess={() => handleQuickAdjustSuccess(quickAdjustModal.stock)}
          onClose={() => setQuickAdjustModal({ show: false, stock: null, type: null })}
        />
      )}

      {/* Stock Settings Modal */}
      {showSettingsModal && selectedStock && (
        <StockSettingsModal
          stock={selectedStock}
          products={products}
          warehouses={warehouses}
          onSuccess={handleSettingsSuccess}
          onClose={() => {
            setShowSettingsModal(false);
            setSelectedStock(null);
          }}
        />
      )}

      {/* Stock Transfer Modal */}
      {showTransferModal && (
        <StockTransferModal
          stock={selectedStock}
          onSuccess={handleTransferSuccess}
          onClose={() => {
            setShowTransferModal(false);
            setSelectedStock(null);
            setLockCustomerTransfer(false);
          }}
          lockToCustomerDelivery={lockCustomerTransfer}
        />
      )}

      {reservationStock && (
        <StockReservationBreakdown
          stockId={reservationStock.id}
          productName={reservationStock.product?.name}
          warehouseName={reservationStock.warehouse?.name}
          onClose={() => setReservationStock(null)}
        />
      )}

      {showHandoverModal && (
        <ServiceHandoverModal
          onClose={() => {
            setShowHandoverModal(false);
            // Yenileme kapanışta, kayıt anında değil: fetchAllData sayfa seviyesindeki
            // loading bayrağını kaldırıyor ve Stock.js o sırada tüm ağacı tek bir
            // spinner'la değiştiriyor. Kayıttan hemen sonra çağrılırsa modal daha
            // makbuz numarasını ve yazdır düğmesini gösteremeden sökülüyor.
            fetchAllData();
            fetchStocks(stockPage);
          }}
        />
      )}

      {transferDetailModal.show && transferDetailModal.transfer && (
        <div
          className="modal show d-block"
          tabIndex="-1"
          style={{ backgroundColor: 'rgba(0,0,0,0.5)', zIndex: 2000 }}
        >
          <div className="modal-dialog modal-lg modal-dialog-centered modal-dialog-scrollable">
            <div className="modal-content shadow border-0 rounded-4">
              <div
                className="modal-header text-white"
                style={{ background: 'linear-gradient(135deg, #2563eb 0%, #1d4ed8 100%)' }}
              >
                <h5 className="modal-title">
                  <i className="fas fa-eye me-2"></i>
                  Transfer {transferDetailModal.transfer.id} Detayı
                </h5>
                <button
                  type="button"
                  className="btn-close btn-close-white"
                  onClick={closeTransferDetailModal}
                ></button>
              </div>
              <div className="modal-body">
                {(() => {
                  const t = transferDetailModal.transfer;
                  const items =
                    Array.isArray(t.items) && t.items.length
                      ? t.items
                      : Array.isArray(t.transferItems)
                        ? t.transferItems
                        : [];
                  const routeLabel =
                    (t.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY'
                      ? `${t.sourceWarehouse?.name || '-'} → ${t.customerFullName || 'Müşteri'}`
                      : `${t.sourceWarehouse?.name || '-'} → ${t.destinationWarehouse?.name || '-'}`;
                  const sourceType = (t.sourceWarehouse?.warehouseType || '').toUpperCase();
                  const isEmanetSource = sourceType.includes('EMANET');
                  return (
                    <>
                      <div className="row g-3 mb-3">
                        <div className="col-md-4">
                          <div className="border rounded-3 p-3 h-100">
                            <small className="text-muted text-uppercase">Transfer Tipi</small>
                            <div className="fw-semibold">{getTransferTypeLabel(t.transferType)}</div>
                          </div>
                        </div>
                        <div className="col-md-4">
                          <div className="border rounded-3 p-3 h-100">
                            <small className="text-muted text-uppercase d-block mb-1">Durum</small>
                            {(() => {
                              // Listedeki rozetle aynı kural: planlı sevkiyatta durum
                              // IN_TRANSIT ama mal depoda, "Yolda" yazması yanlış olur.
                              const detailPlan =
                                t.scheduledDeliveryAt && t.status !== 'COMPLETED' && t.status !== 'CANCELLED'
                                  ? describeDeliveryPlan(t.scheduledDeliveryAt)
                                  : null;
                              const meta = detailPlan
                                ? {
                                    bootstrap: detailPlan.badgeClass,
                                    icon: detailPlan.icon,
                                    label: detailPlan.label,
                                  }
                                : getTransferStatusMeta(t.status);
                              return (
                                <span className={`badge bg-${meta.bootstrap}`}>
                                  <i className={`fas fa-${meta.icon} me-1`}></i>
                                  {meta.label}
                                </span>
                              );
                            })()}
                          </div>
                        </div>
                        <div className="col-md-4">
                          <div className="border rounded-3 p-3 h-100">
                            {/* Planlı sevkiyatta bu tarih malın çıktığı an değil, makbuzun
                                kesildiği an. Etiket değişmezse iki ayrı olgu tek tarihmiş
                                gibi okunuyor. */}
                            <small className="text-muted text-uppercase">
                              {t.scheduledDeliveryAt ? 'Belge Tarihi' : 'Tarih'}
                            </small>
                            <div className="fw-semibold">
                              {formatDateInTurkeyTimezone(t.transferDate, {
                                year: 'numeric',
                                month: '2-digit',
                                day: '2-digit',
                                hour: '2-digit',
                                minute: '2-digit',
                              })}
                            </div>
                            {t.scheduledDeliveryAt && (
                              <div className="small mt-2 pt-2 border-top">
                                <span className="text-muted text-uppercase d-block">Planlanan Teslim</span>
                                <span className="fw-semibold">
                                  {formatDateInTurkeyTimezone(t.scheduledDeliveryAt, {
                                    year: 'numeric',
                                    month: '2-digit',
                                    day: '2-digit',
                                    hour: '2-digit',
                                    minute: '2-digit',
                                  })}
                                </span>
                              </div>
                            )}
                          </div>
                        </div>
                      </div>
                      <div className="row g-3 mb-4">
                        <div className="col-md-6">
                          <div className="border rounded-3 p-3 h-100">
                            <small className="text-muted text-uppercase">Rota</small>
                            <div className="fw-semibold">{routeLabel}</div>
                            {t.customerAddress && (
                              <small className="text-muted d-block mt-1">
                                <i className="fas fa-map-marker-alt me-1"></i>
                                {t.customerAddress}
                              </small>
                            )}
                          </div>
                        </div>
                        <div className="col-md-6">
                          <div className="border rounded-3 p-3 h-100">
                            <small className="text-muted text-uppercase">Sürücü / Araç</small>
                            <div className="fw-semibold">{t.driverName || '-'}</div>
                            <small className="text-muted d-block">{t.driverPhone || ''}</small>
                            {t.vehiclePlate && (
                              <span className="badge bg-secondary mt-2">
                                <i className="fas fa-car me-1"></i>
                                {t.vehiclePlate}
                              </span>
                            )}
                          </div>
                        </div>
                      </div>
                      {(t.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY' && (
                        <div className="border rounded-3 p-3 mb-4">
                          <div className="d-flex align-items-center justify-content-between gap-2 mb-2">
                            <small className="text-muted text-uppercase">E-ticaret müşteri kaydı</small>
                            {t.orderNumber && (
                              <span className="badge bg-primary-subtle text-primary">
                                <i className="fas fa-receipt me-1"></i>
                                Sipariş {t.orderNumber}
                              </span>
                            )}
                          </div>
                          <CustomerLinkPicker
                            customer={t.linkedCustomer}
                            onPick={(customer) => linkTransferCustomer(t.id, customer)}
                            hint="Bu alıcı sitede kayıtlı değilse boş kalabilir; kaydı sonradan bulup eşleştirebilirsiniz."
                          />
                        </div>
                      )}
                      {/* Makbuz paneli ürün listesinin ÜSTÜNDE duruyor. Sonda dururken
                          modalin ~1500px altında kalıyordu: makbuz basmak veya imzalı
                          nüsha yüklemek için detayı açan kişi her seferinde birkaç ekran
                          kaydırmak zorundaydı — oysa detayı açmasının başlıca sebebi bu. */}
                      <DeliveryReceiptPanel
                        transfer={t}
                        isAdmin={isAdmin}
                        canConfirmDelivery={isAdmin || role === 'STOCK_OUT'}
                        autoFocus={transferDetailModal.focusReceipt}
                        onChanged={() => setTransferReceiptsVersion((v) => v + 1)}
                        onTransferChanged={applyTransferUpdate}
                      />
                      {/* Makbuzun hemen altında: iade, kâğıdın değil sevkiyatın olayı ama
                          ikisine de aynı sebeple bakılıyor — mal ne oldu? */}
                      <TransferReturnPanel
                        transfer={t}
                        isAdmin={isAdmin}
                        onTransferChanged={applyTransferUpdate}
                      />
                      <h6 className="fw-bold mb-2 mt-4 d-flex align-items-center justify-content-between">
                        <span>
                          <i className="fas fa-box me-2"></i>
                          Ürünler
                        </span>
                        <small className="text-muted">
                          Ürün başına 1 fotoğraf eklenebilir (varsa aşağıda küçük önizleme olarak gösterilir).
                        </small>
                      </h6>
                      {items.length === 0 ? (
                        <p className="text-muted small mb-4">Ürün bilgisi bulunamadı.</p>
                      ) : (
                        <div className="table-responsive mb-4">
                          <table className="table table-sm align-middle">
                            <thead className="table-light">
                              <tr>
                                <th>Ürün</th>
                                <th>SKU</th>
                                <th className="text-center">Fotoğraf</th>
                                <th className="text-end">Miktar</th>
                              </tr>
                            </thead>
                            <tbody>
                              {items.map((item, idx) => {
                                const photoMeta = transferDetailPhotos[item.id];
                                const hasPhoto = !!photoMeta && photoMeta.hasPhoto !== false;
                                const baseThumbUrl = photoMeta?.thumbnailUrl || photoMeta?.viewUrl;
                                // Add a timestamp for cache-busting (only when the photo is updated)
                                const updateTimestamp = photoUpdateTimestamps[item.id];
                                const thumbUrl = baseThumbUrl
                                  ? updateTimestamp
                                    ? `${baseThumbUrl}${baseThumbUrl.includes('?') ? '&' : '?'}_t=${updateTimestamp}`
                                    : baseThumbUrl
                                  : null;
                                return (
                                  <tr key={`${t.id}-detail-${item.id || idx}`}>
                                    <td>
                                      <div className="fw-semibold">{item.product?.name || '-'}</div>
                                      {isEmanetSource && item.customerName && (
                                        <small className="badge text-bg-light border mt-1">
                                          <i className="fas fa-user me-1"></i>
                                          {item.customerName}
                                          {item.customerPhone ? ` • ${item.customerPhone}` : ''}
                                        </small>
                                      )}
                                    </td>
                                    <td>{item.product?.sku || '-'}</td>
                                    <td className="text-center" style={{ minWidth: '110px' }}>
                                      <div className="d-flex flex-column align-items-center gap-1">
                                        {hasPhoto && thumbUrl ? (
                                          <div
                                            className="border rounded shadow-sm bg-white"
                                            style={{
                                              width: 48,
                                              height: 48,
                                              overflow: 'hidden',
                                              cursor: 'pointer',
                                            }}
                                            title="Fotoğrafı büyüt"
                                            onClick={() =>
                                              openTransferLightbox(t, items, transferDetailPhotos, item.id)
                                            }
                                          >
                                            <img
                                              key={thumbUrl}
                                              src={thumbUrl}
                                              alt="Ürün fotoğrafı"
                                              style={{ width: '100%', height: '100%', objectFit: 'cover' }}
                                            />
                                          </div>
                                        ) : (
                                          <span className="text-muted small">Yok</span>
                                        )}
                                        <div className="d-flex flex-column align-items-center gap-1">
                                          <label
                                            className="btn btn-link btn-xs p-0"
                                            style={{ fontSize: '0.7rem' }}
                                          >
                                            <i className="fas fa-camera me-1"></i>
                                            {hasPhoto ? 'Değiştir' : 'Ekle'}
                                            <input
                                              type="file"
                                              accept="image/*"
                                              className="d-none"
                                              onChange={(e) => {
                                                const file = e.target.files && e.target.files[0];
                                                e.target.value = '';
                                                if (file) {
                                                  handleDetailPhotoChange(t, item, file);
                                                }
                                              }}
                                            />
                                          </label>
                                          {hasPhoto && (
                                            <button
                                              type="button"
                                              className="btn btn-link btn-xs text-danger p-0"
                                              style={{ fontSize: '0.7rem' }}
                                              onClick={() => handleDetailPhotoRemove(t, item)}
                                            >
                                              <i className="fas fa-trash-alt me-1"></i>
                                              Kaldır
                                            </button>
                                          )}
                                        </div>
                                      </div>
                                    </td>
                                    <td className="text-end">{item.quantity}</td>
                                  </tr>
                                );
                              })}
                            </tbody>
                          </table>
                        </div>
                      )}
                      {(t.notes || t.completionNote || t.cancellationReason) && (
                        <div className="row g-3">
                          {t.notes && (
                            <div className="col-md-4">
                              <div className="border rounded-3 p-3 h-100">
                                <small className="text-muted text-uppercase">Transfer Notu</small>
                                <p className="mb-0 small">{t.notes}</p>
                              </div>
                            </div>
                          )}
                          {t.completionNote && (
                            <div className="col-md-4">
                              <div className="border rounded-3 p-3 h-100">
                                <small className="text-muted text-uppercase">Tamamlama Notu</small>
                                <p className="mb-0 small">{t.completionNote}</p>
                              </div>
                            </div>
                          )}
                          {t.cancellationReason && (
                            <div className="col-md-4">
                              <div className="border rounded-3 p-3 h-100">
                                <small className="text-muted text-uppercase">İptal Nedeni</small>
                                <p className="mb-0 small text-danger">{t.cancellationReason}</p>
                              </div>
                            </div>
                          )}
                        </div>
                      )}
                    </>
                  );
                })()}
              </div>
              <div className="modal-footer bg-light">
                <button type="button" className="btn btn-secondary" onClick={closeTransferDetailModal}>
                  <i className="fas fa-times me-2"></i>
                  Kapat
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {transferLightbox.show && transferLightbox.images.length > 0 && (
        <div
          className="position-fixed top-0 start-0 w-100 h-100"
          style={{ backgroundColor: 'rgba(0,0,0,0.85)', zIndex: 3000 }}
          onClick={() => setTransferLightbox({ show: false, images: [], index: 0 })}
        >
          <div
            className="d-flex flex-column justify-content-center align-items-center h-100"
            onClick={(e) => e.stopPropagation()}
          >
            <button
              type="button"
              className="btn btn-sm btn-light position-absolute top-0 end-0 m-3"
              onClick={() => setTransferLightbox({ show: false, images: [], index: 0 })}
            >
              <i className="fas fa-times me-1"></i>
              Kapat
            </button>
            <div className="text-white mb-2 small">
              {transferLightbox.images[transferLightbox.index].title}
            </div>
            <div className="d-flex align-items-center justify-content-center w-100 px-3">
              <button
                type="button"
                className="btn btn-outline-light me-3 d-none d-sm-inline-flex"
                onClick={() =>
                  setTransferLightbox((prev) => ({
                    ...prev,
                    index: (prev.index - 1 + prev.images.length) % prev.images.length,
                  }))
                }
              >
                <i className="fas fa-chevron-left"></i>
              </button>
              <div
                className="bg-black rounded-3 shadow-lg d-flex justify-content-center align-items-center"
                style={{
                  maxWidth: '90vw',
                  maxHeight: '80vh',
                  overflow: 'hidden',
                }}
              >
                <img
                  src={transferLightbox.images[transferLightbox.index].src}
                  alt={transferLightbox.images[transferLightbox.index].title}
                  style={{
                    maxWidth: '100%',
                    maxHeight: '80vh',
                    objectFit: 'contain',
                  }}
                />
              </div>
              <button
                type="button"
                className="btn btn-outline-light ms-3 d-none d-sm-inline-flex"
                onClick={() =>
                  setTransferLightbox((prev) => ({
                    ...prev,
                    index: (prev.index + 1) % prev.images.length,
                  }))
                }
              >
                <i className="fas fa-chevron-right"></i>
              </button>
            </div>
            {transferLightbox.images.length > 1 && (
              <div className="mt-2 text-white-50 small">
                {transferLightbox.index + 1} / {transferLightbox.images.length}
              </div>
            )}
          </div>
        </div>
      )}

      {/* Transfer History Section */}
      {showTransferHistory && (
        <div className="mt-4">
          {/* Statistics Cards */}
          <div className="row g-3 mb-4">
            <div className="col-6 col-lg">
              <div className="card border-warning shadow-sm h-100">
                <div className="card-body text-center">
                  <i className="fas fa-clock fa-2x text-warning mb-2"></i>
                  <h3 className="mb-0">{getStatusCount('PENDING')}</h3>
                  <p className="text-muted mb-0 small">Beklemede</p>
                </div>
              </div>
            </div>
            {/* Planlı teslimat kendi kartında: sevkiyat IN_TRANSIT ("rezerve tutuluyor")
                ama mal depoda. "Yolda" sayacında kalsaydı aynı kayıt listede "Planlandı"
                rozetiyle görünürken sayaçta "Yolda" sayılırdı — iki ekran aynı kaydı iki
                farklı şey sanardı. Sunucu da onları IN_TRANSIT sayacından düşüyor. */}
            <div className="col-6 col-lg">
              <div className="card border-warning shadow-sm h-100">
                <div className="card-body text-center">
                  <i className="fas fa-calendar-day fa-2x text-warning mb-2"></i>
                  <h3 className="mb-0">{getStatusCount('SCHEDULED')}</h3>
                  <p className="text-muted mb-0 small">Planlı Teslimat</p>
                </div>
              </div>
            </div>
            <div className="col-6 col-lg">
              <div className="card border-info shadow-sm h-100">
                <div className="card-body text-center">
                  <i className="fas fa-truck fa-2x text-info mb-2"></i>
                  <h3 className="mb-0">{getStatusCount('IN_TRANSIT')}</h3>
                  <p className="text-muted mb-0 small">Yolda</p>
                </div>
              </div>
            </div>
            <div className="col-6 col-lg">
              <div className="card border-success shadow-sm h-100">
                <div className="card-body text-center">
                  <i className="fas fa-check-circle fa-2x text-success mb-2"></i>
                  <h3 className="mb-0">{getStatusCount('COMPLETED')}</h3>
                  <p className="text-muted mb-0 small">Tamamlandı</p>
                </div>
              </div>
            </div>
            <div className="col-6 col-lg">
              <div className="card border-danger shadow-sm h-100">
                <div className="card-body text-center">
                  <i className="fas fa-times-circle fa-2x text-danger mb-2"></i>
                  <h3 className="mb-0">{getStatusCount('CANCELLED')}</h3>
                  <p className="text-muted mb-0 small">İptal Edildi</p>
                </div>
              </div>
            </div>
          </div>

          <div className="d-flex flex-wrap gap-2 mb-3">
            <span className="badge rounded-pill bg-primary bg-opacity-10 text-primary py-2 px-3">
              <i className="fas fa-warehouse me-1"></i>
              Depo Transferi: {warehouseTransferCount}
            </span>
            <span className="badge rounded-pill bg-info bg-opacity-10 text-info py-2 px-3">
              <i className="fas fa-shipping-fast me-1"></i>
              Müşteri Sevkiyatı: {customerTransferCount}
            </span>
          </div>

          {/* Filter Buttons */}
          <div className="card mb-3">
            <div className="card-body">
              <div className="d-flex justify-content-between align-items-center flex-wrap gap-2">
                <div className="btn-group" role="group">
                  <input
                    type="radio"
                    className="btn-check"
                    name="transferStatus"
                    id="status-all"
                    value="ALL"
                    checked={transferStatusFilter === 'ALL'}
                    onChange={(e) => setTransferStatusFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-secondary" htmlFor="status-all">
                    <i className="fas fa-list me-1"></i>
                    Tümü ({totalTransfers})
                  </label>

                  <input
                    type="radio"
                    className="btn-check"
                    name="transferStatus"
                    id="status-pending"
                    value="PENDING"
                    checked={transferStatusFilter === 'PENDING'}
                    onChange={(e) => setTransferStatusFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-warning" htmlFor="status-pending">
                    <i className="fas fa-clock me-1"></i>
                    Beklemede
                  </label>

                  {/* Planlı teslimat kuyruğu. Durum filtreleriyle aynı grupta ama sunucuya
                      status olarak gitmiyor: planlı bir sevkiyat PENDING de IN_TRANSIT de
                      olabilir, kesit durumun üstüne biniyor. */}
                  <input
                    type="radio"
                    className="btn-check"
                    name="transferStatus"
                    id="status-scheduled"
                    value="SCHEDULED"
                    checked={transferStatusFilter === 'SCHEDULED'}
                    onChange={(e) => setTransferStatusFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-warning" htmlFor="status-scheduled">
                    <i className="fas fa-calendar-day me-1"></i>
                    Planlı
                  </label>

                  <input
                    type="radio"
                    className="btn-check"
                    name="transferStatus"
                    id="status-transit"
                    value="IN_TRANSIT"
                    checked={transferStatusFilter === 'IN_TRANSIT'}
                    onChange={(e) => setTransferStatusFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-info" htmlFor="status-transit">
                    <i className="fas fa-truck me-1"></i>
                    Yolda
                  </label>

                  <input
                    type="radio"
                    className="btn-check"
                    name="transferStatus"
                    id="status-completed"
                    value="COMPLETED"
                    checked={transferStatusFilter === 'COMPLETED'}
                    onChange={(e) => setTransferStatusFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-success" htmlFor="status-completed">
                    <i className="fas fa-check-circle me-1"></i>
                    Tamamlandı
                  </label>

                  <input
                    type="radio"
                    className="btn-check"
                    name="transferStatus"
                    id="status-cancelled"
                    value="CANCELLED"
                    checked={transferStatusFilter === 'CANCELLED'}
                    onChange={(e) => setTransferStatusFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-danger" htmlFor="status-cancelled">
                    <i className="fas fa-times-circle me-1"></i>
                    İptal
                  </label>
                </div>

                <div className="text-muted small">
                  <i className="fas fa-info-circle me-1"></i>
                  Toplam {totalTransfers} transfer
                </div>
              </div>

              <div className="d-flex flex-wrap gap-2 mt-3">
                <div className="btn-group btn-group-sm" role="group" aria-label="Transfer tipi filtresi">
                  <input
                    type="radio"
                    className="btn-check"
                    name="transferType"
                    id="type-all"
                    value="ALL"
                    checked={transferTypeFilter === 'ALL'}
                    onChange={(e) => setTransferTypeFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-secondary" htmlFor="type-all">
                    <i className="fas fa-stream me-1"></i>
                    Tüm Tipler
                  </label>

                  <input
                    type="radio"
                    className="btn-check"
                    name="transferType"
                    id="type-warehouse"
                    value="WAREHOUSE"
                    checked={transferTypeFilter === 'WAREHOUSE'}
                    onChange={(e) => setTransferTypeFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-primary" htmlFor="type-warehouse">
                    <i className="fas fa-warehouse me-1"></i>
                    Depo
                  </label>

                  <input
                    type="radio"
                    className="btn-check"
                    name="transferType"
                    id="type-customer"
                    value="CUSTOMER_DELIVERY"
                    checked={transferTypeFilter === 'CUSTOMER_DELIVERY'}
                    onChange={(e) => setTransferTypeFilter(e.target.value)}
                  />
                  <label className="btn btn-outline-info" htmlFor="type-customer">
                    <i className="fas fa-shipping-fast me-1"></i>
                    Müşteri
                  </label>
                </div>
              </div>

              {/* Advanced transfer filters */}
              <div className="row g-2 mt-3">
                <div className="col-md-4">
                  <div className="input-group">
                    <span className="input-group-text">
                      <i className="fas fa-box"></i>
                    </span>
                    <input
                      type="text"
                      className="form-control"
                      placeholder="Ürün adı ara..."
                      value={transferProductName}
                      onChange={(e) => setTransferProductName(e.target.value)}
                    />
                  </div>
                </div>
                <div className="col-md-4">
                  <div className="input-group">
                    <span className="input-group-text">
                      <i className="fas fa-barcode"></i>
                    </span>
                    <input
                      type="text"
                      className="form-control"
                      placeholder="Stok kodu (SKU) ara..."
                      value={transferSku}
                      onChange={(e) => setTransferSku(e.target.value)}
                    />
                  </div>
                </div>
                <div className="col-md-4">
                  <div className="input-group">
                    <span className="input-group-text">
                      <i className="fas fa-id-card"></i>
                    </span>
                    <input
                      type="text"
                      className="form-control"
                      placeholder="Şoför adı ara..."
                      value={transferDriver}
                      onChange={(e) => setTransferDriver(e.target.value)}
                    />
                  </div>
                </div>
              </div>
              <div className="row g-2 mt-2">
                <div className="col-md-12">
                  <div className="input-group">
                    <span className="input-group-text">
                      <i className="fas fa-user-tag"></i>
                    </span>
                    <input
                      type="text"
                      className="form-control"
                      placeholder="Müşteri ara — ad veya telefon"
                      value={transferCustomer}
                      onChange={(e) => setTransferCustomer(e.target.value)}
                    />
                    {transferCustomer && (
                      <button
                        className="btn btn-outline-secondary"
                        type="button"
                        onClick={() => setTransferCustomer('')}
                        title="Temizle"
                      >
                        <i className="fas fa-times"></i>
                      </button>
                    )}
                  </div>
                </div>
              </div>
              <div className="row g-2 mt-2">
                <div className="col-md-12">
                  <div className="input-group">
                    <span className="input-group-text">
                      <i className="fas fa-sticky-note"></i>
                    </span>
                    <input
                      type="text"
                      className="form-control"
                      placeholder="Notlarda ara..."
                      value={transferNotes}
                      onChange={(e) => setTransferNotes(e.target.value)}
                    />
                  </div>
                </div>
              </div>
              {/* Transfer Date Filters (date + optional time) */}
              <div className="row g-2 mt-3">
                <div className="col-md-12">
                  <h6 className="text-muted mb-2">
                    <i className="fas fa-calendar-alt me-2"></i>
                    Tarih Filtreleri
                  </h6>
                </div>
                <div className="col-md-3">
                  <label className="form-label small text-muted">Transfer Tarihi (Başlangıç)</label>
                  <div className="d-flex gap-1 flex-wrap">
                    <input
                      type="date"
                      className="form-control"
                      value={transferDateFrom}
                      onChange={(e) => setTransferDateFrom(e.target.value)}
                      style={{ flex: '1 1 120px' }}
                    />
                    <input
                      type="time"
                      className="form-control"
                      value={transferDateFromTime}
                      onChange={(e) => setTransferDateFromTime(e.target.value)}
                      title="Saat (opsiyonel)"
                      style={{ maxWidth: '95px' }}
                    />
                  </div>
                </div>
                <div className="col-md-3">
                  <label className="form-label small text-muted">Transfer Tarihi (Bitiş)</label>
                  <div className="d-flex gap-1 flex-wrap">
                    <input
                      type="date"
                      className="form-control"
                      value={transferDateTo}
                      onChange={(e) => setTransferDateTo(e.target.value)}
                      min={transferDateFrom || undefined}
                      style={{ flex: '1 1 120px' }}
                    />
                    <input
                      type="time"
                      className="form-control"
                      value={transferDateToTime}
                      onChange={(e) => setTransferDateToTime(e.target.value)}
                      title="Saat (opsiyonel)"
                      style={{ maxWidth: '95px' }}
                    />
                  </div>
                </div>
                <div className="col-md-3">
                  <label className="form-label small text-muted">Oluşturulma Tarihi (Başlangıç)</label>
                  <div className="d-flex gap-1 flex-wrap">
                    <input
                      type="date"
                      className="form-control"
                      value={transferCreatedAtFrom}
                      onChange={(e) => setTransferCreatedAtFrom(e.target.value)}
                      style={{ flex: '1 1 120px' }}
                    />
                    <input
                      type="time"
                      className="form-control"
                      value={transferCreatedAtFromTime}
                      onChange={(e) => setTransferCreatedAtFromTime(e.target.value)}
                      title="Saat (opsiyonel)"
                      style={{ maxWidth: '95px' }}
                    />
                  </div>
                </div>
                <div className="col-md-3">
                  <label className="form-label small text-muted">Oluşturulma Tarihi (Bitiş)</label>
                  <div className="d-flex gap-1 flex-wrap">
                    <input
                      type="date"
                      className="form-control"
                      value={transferCreatedAtTo}
                      onChange={(e) => setTransferCreatedAtTo(e.target.value)}
                      min={transferCreatedAtFrom || undefined}
                      style={{ flex: '1 1 120px' }}
                    />
                    <input
                      type="time"
                      className="form-control"
                      value={transferCreatedAtToTime}
                      onChange={(e) => setTransferCreatedAtToTime(e.target.value)}
                      title="Saat (opsiyonel)"
                      style={{ maxWidth: '95px' }}
                    />
                  </div>
                </div>
                <div className="col-md-12 d-flex flex-wrap gap-2 align-items-end">
                  {(transferDateFrom || transferDateTo) && (
                    <button
                      type="button"
                      className="btn btn-sm btn-outline-danger"
                      onClick={() => {
                        setTransferDateFrom('');
                        setTransferDateTo('');
                        setTransferDateFromTime('');
                        setTransferDateToTime('');
                      }}
                      title="Transfer tarihi filtrelerini temizle"
                    >
                      <i className="fas fa-calendar-times me-1"></i>
                      Transfer Tarihini Temizle
                    </button>
                  )}
                  {(transferCreatedAtFrom || transferCreatedAtTo) && (
                    <button
                      type="button"
                      className="btn btn-sm btn-outline-warning text-dark"
                      onClick={() => {
                        setTransferCreatedAtFrom('');
                        setTransferCreatedAtTo('');
                        setTransferCreatedAtFromTime('');
                        setTransferCreatedAtToTime('');
                      }}
                      title="Oluşturulma tarihi filtrelerini temizle"
                    >
                      <i className="fas fa-calendar-minus me-1"></i>
                      Oluşturulma Tarihini Temizle
                    </button>
                  )}
                  {(transferDateFrom || transferDateTo || transferCreatedAtFrom || transferCreatedAtTo) && (
                    <button
                      type="button"
                      className="btn btn-sm btn-outline-secondary"
                      onClick={() => {
                        setTransferDateFrom('');
                        setTransferDateTo('');
                        setTransferCreatedAtFrom('');
                        setTransferCreatedAtTo('');
                        setTransferDateFromTime('');
                        setTransferDateToTime('');
                        setTransferCreatedAtFromTime('');
                        setTransferCreatedAtToTime('');
                      }}
                      title="Tüm tarih filtrelerini temizle"
                    >
                      <i className="fas fa-times me-1"></i>
                      Tüm Tarih Filtrelerini Temizle
                    </button>
                  )}
                </div>
              </div>
              <div className="row g-2 mt-2">
                <div className="col-md-6">
                  <SearchableSelect
                    value={transferSourceWarehouseId}
                    onChange={(id) => setTransferSourceWarehouseId(id != null ? Number(id) : null)}
                    searchEndpoint="/api/warehouses"
                    placeholder="Kaynak depo ara..."
                    allowClear={true}
                    clearText="Temizle"
                    wrapperClassName="mb-0"
                    renderOption={(w) => w.name}
                  />
                </div>
                <div className="col-md-6">
                  <SearchableSelect
                    value={transferDestinationWarehouseId}
                    onChange={(id) => setTransferDestinationWarehouseId(id != null ? Number(id) : null)}
                    searchEndpoint="/api/warehouses"
                    placeholder="Hedef depo ara..."
                    allowClear={true}
                    clearText="Temizle"
                    wrapperClassName="mb-0"
                    renderOption={(w) => w.name}
                  />
                </div>
              </div>
              <div className="col-md-12 d-flex flex-wrap gap-2 mt-1">
                {(transferProductName ||
                  transferSku ||
                  transferDriver ||
                  transferCustomer ||
                  transferNotes ||
                  transferSourceWarehouseId ||
                  transferDestinationWarehouseId) && (
                  <button
                    className="btn btn-sm btn-outline-secondary"
                    onClick={() => {
                      setTransferProductName('');
                      setTransferSku('');
                      setTransferDriver('');
                      setTransferCustomer('');
                      setTransferNotes('');
                      setTransferSourceWarehouseId(null);
                      setTransferDestinationWarehouseId(null);
                    }}
                  >
                    <i className="fas fa-times me-1"></i>
                    Transfer filtrelerini temizle
                  </button>
                )}
              </div>
            </div>
          </div>

          {transfers.length > 0 && (
            <div className="mobile-selection-toolbar d-lg-none mb-3">
              <div className="d-flex flex-wrap justify-content-between align-items-center gap-2">
                <div className="fw-semibold">Seçili transfer: {selectedTransferCount}</div>
                <div className="d-flex flex-wrap gap-2">
                  <button
                    type="button"
                    className="btn btn-sm btn-outline-primary"
                    onClick={toggleSelectAllVisibleTransfers}
                  >
                    {areAllVisibleTransfersSelected ? 'Seçimi Kaldır' : 'Tümünü Seç'}
                  </button>
                  {selectedTransferCount > 0 && (
                    <>
                      <button
                        type="button"
                        className="btn btn-sm btn-primary"
                        disabled={bulkReceiptBusy}
                        onClick={() => downloadSelectedReceipts([...selectedTransfers])}
                        title="Seçili sevkiyatların makbuzlarını tek PDF olarak indirir"
                      >
                        <i
                          className={`fas ${bulkReceiptBusy ? 'fa-spinner fa-spin' : 'fa-file-pdf'} me-1`}
                        ></i>
                        Makbuzları İndir
                      </button>
                      <button
                        type="button"
                        className="btn btn-sm btn-outline-secondary"
                        onClick={clearSelectedTransfers}
                      >
                        Seçimi Temizle
                      </button>
                      <button
                        type="button"
                        className="btn btn-sm btn-danger"
                        onClick={() => handleBatchDeleteTransfers([...selectedTransfers])}
                      >
                        Seçilileri Sil
                      </button>
                    </>
                  )}
                </div>
              </div>
            </div>
          )}

          <div className="card shadow-sm">
            <div
              className="card-header bg-gradient text-white"
              style={{ background: 'linear-gradient(135deg, #667eea 0%, #764ba2 100%)' }}
            >
              <div className="d-flex justify-content-between align-items-center">
                <h5 className="mb-0">
                  <i className="fas fa-history me-2"></i>
                  Transfer Geçmişi
                </h5>
              </div>
            </div>
            {selectedTransferCount > 0 && isAdmin && (
              <div className="alert alert-warning d-flex justify-content-between align-items-center flex-wrap gap-2 m-3 mb-0">
                <div className="fw-semibold">
                  <i className="fas fa-check-square me-2"></i>
                  {selectedTransferCount} transfer seçildi
                </div>
                <div className="d-flex gap-2 flex-wrap">
                  <button
                    type="button"
                    className="btn btn-sm btn-primary"
                    disabled={bulkReceiptBusy}
                    onClick={() => downloadSelectedReceipts([...selectedTransfers])}
                    title="Seçili sevkiyatların makbuzlarını tek PDF olarak indirir"
                  >
                    <i className={`fas ${bulkReceiptBusy ? 'fa-spinner fa-spin' : 'fa-file-pdf'} me-1`}></i>
                    Makbuzları İndir
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-outline-secondary"
                    onClick={clearSelectedTransfers}
                  >
                    Seçimi Temizle
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-danger"
                    onClick={() => handleBatchDeleteTransfers([...selectedTransfers])}
                  >
                    <i className="fas fa-trash me-1"></i>
                    Seçilileri Sil
                  </button>
                </div>
              </div>
            )}
            <div className="card-body p-0">
              <div className="px-3 pt-3 d-flex justify-content-end align-items-center mb-2 gap-2 flex-wrap">
                <div className="page-size-control d-flex align-items-center flex-wrap">
                  <span className="form-label mb-0 small text-muted">Sayfa Boyutu</span>
                  <select
                    className="form-select form-select-sm page-size-select"
                    value={transferPageSize}
                    onChange={handleTransferPageSizeChange}
                  >
                    {PAGE_SIZE_OPTIONS.map((size) => (
                      <option key={`transfer-page-${size}`} value={size}>
                        {size}
                      </option>
                    ))}
                  </select>
                </div>
              </div>
              {transfers.length === 0 ? (
                <div className="text-center py-5">
                  <i className="fas fa-inbox fa-4x text-muted mb-3"></i>
                  <h5 className="text-muted">
                    {transferStatusFilter === 'ALL'
                      ? 'Henüz transfer kaydı bulunmuyor'
                      : transferStatusFilter === 'SCHEDULED'
                        ? 'Planlanmış teslimat bulunmuyor'
                        : `${transferStatusFilter === 'PENDING' ? 'Beklemede' : transferStatusFilter === 'IN_TRANSIT' ? 'Yolda' : transferStatusFilter === 'COMPLETED' ? 'Tamamlanmış' : 'İptal edilmiş'} transfer bulunmuyor`}
                  </h5>
                  <p className="text-muted">
                    {transferStatusFilter === 'ALL' &&
                      'İlk transferi oluşturmak için stok listesinden "Transfer Yap" butonuna tıklayın.'}
                  </p>
                </div>
              ) : (
                <>
                  {/* Desktop Table View */}
                  <div className="breakpoint-1155-desktop table-responsive" style={{ overflowX: 'auto' }}>
                    <table className="table table-hover table-sm mb-0 align-middle transfer-table-compact">
                      {/* Fixed layout for desktop - on wide screens */}
                      {/* Sütun genişlikleri, sırasıyla: seçim, no, tarih, ürün, kaynak,
                          hedef, adet, şoför, plaka, durum, işlemler.

                          Açıklamalar <col /> ile aynı satırda durunca aradaki boşluk bir
                          metin düğümü oluyor ve React her render'da "whitespace text nodes
                          cannot appear as a child of colgroup" uyarısı basıyordu. Satır
                          sonundaki boşluk JSX tarafından atılıyor, satır ortasındaki
                          atılmıyor — bu yüzden açıklama tek blokta yukarıda. */}
                      <colgroup className="d-none d-xl-table-column-group">
                        {isAdmin && <col style={{ width: '40px' }} />}
                        <col style={{ width: '60px' }} />
                        <col style={{ width: '110px' }} />
                        <col style={{ width: '140px' }} />
                        <col style={{ width: '140px' }} />
                        <col style={{ width: '140px' }} />
                        <col style={{ width: '70px' }} />
                        <col style={{ width: '110px' }} />
                        <col style={{ width: '70px' }} />
                        <col style={{ width: '90px' }} />
                        <col style={{ width: '140px' }} />
                      </colgroup>
                      <thead
                        className="table-light sticky-top"
                        style={{ position: 'sticky', top: 0, zIndex: 10 }}
                      >
                        <tr>
                          {isAdmin && (
                            <th className="text-center align-middle" style={{ width: '40px' }}>
                              <div className="form-check mb-0">
                                <input
                                  className="form-check-input"
                                  type="checkbox"
                                  checked={areAllVisibleTransfersSelected}
                                  onChange={toggleSelectAllVisibleTransfers}
                                  disabled={transfers.length === 0}
                                  aria-label="Tümünü seç"
                                />
                              </div>
                            </th>
                          )}
                          <th className="text-center align-middle" style={{ width: '60px' }}>
                            <i className="fas fa-hashtag d-none d-sm-inline me-1"></i>
                            <div className="small">No</div>
                          </th>
                          <th className="align-middle">
                            <i className="fas fa-calendar d-none d-sm-inline me-1"></i>
                            <div className="small">Tarih</div>
                          </th>
                          <th className="align-middle">
                            <i className="fas fa-box d-none d-sm-inline me-1"></i>
                            <div className="small">Ürün</div>
                          </th>
                          <th className="align-middle">
                            <i className="fas fa-warehouse text-danger d-none d-sm-inline me-1"></i>
                            <div className="small">Kaynak</div>
                          </th>
                          <th className="align-middle" style={{ minWidth: '150px' }}>
                            <i className="fas fa-warehouse text-success d-none d-sm-inline me-1"></i>
                            <div className="small">Hedef</div>
                          </th>
                          <th className="text-center align-middle" style={{ width: '70px' }}>
                            <i className="fas fa-boxes d-none d-sm-inline me-1"></i>
                            <div className="small">Adet</div>
                          </th>
                          {/* Driver column - show only on wide screens */}
                          <th className="align-middle d-none d-xl-table-cell">
                            <i className="fas fa-user me-1"></i>
                            <div className="small">Şoför</div>
                          </th>
                          {/* Plate column - show only on wide screens */}
                          <th
                            className="text-center align-middle d-none d-xl-table-cell"
                            style={{ width: '70px' }}
                          >
                            <i className="fas fa-car me-1"></i>
                            <div className="small">Plaka</div>
                          </th>
                          <th className="text-center align-middle" style={{ width: '100px' }}>
                            <i className="fas fa-info-circle d-none d-sm-inline me-1"></i>
                            <div className="small">Durum</div>
                          </th>
                          <th className="text-center align-middle" style={{ width: '140px' }}>
                            <i className="fas fa-cog d-none d-sm-inline me-1"></i>
                            <div className="small">İşlemler</div>
                          </th>
                        </tr>
                      </thead>
                      <tbody>
                        {transfers.map((transfer) => {
                          const statusConfig = {
                            PENDING: { label: 'Beklemede', class: 'warning', icon: 'clock' },
                            IN_TRANSIT: { label: 'Yolda', class: 'info', icon: 'truck' },
                            COMPLETED: { label: 'Tamamlandı', class: 'success', icon: 'check-circle' },
                            CANCELLED: { label: 'İptal Edildi', class: 'danger', icon: 'times-circle' },
                          };
                          // Planlı teslimat, kendi durumu olmayan bir hâl: sevkiyat
                          // IN_TRANSIT (mal rezerve) ama depoda duruyor. "Yolda" yazması
                          // yanlış bilgi — listeye bakan kişi malı aramaya çıkar.
                          const plan =
                            transfer.scheduledDeliveryAt &&
                            transfer.status !== 'COMPLETED' &&
                            transfer.status !== 'CANCELLED'
                              ? describeDeliveryPlan(transfer.scheduledDeliveryAt)
                              : null;
                          const status = plan
                            ? { label: plan.label, class: plan.badgeClass, icon: plan.icon }
                            : statusConfig[transfer.status] || statusConfig.PENDING;
                          const transferItemsPreview = getTransferItemsList(transfer);
                          const totalQuantity = getTransferTotalQuantity(transfer);
                          const awaitingApproval =
                            (transfer.approvalStatus || '').toUpperCase() === 'PENDING';
                          const approvalRejected =
                            (transfer.approvalStatus || '').toUpperCase() === 'REJECTED';
                          const isDeleteRequest = !!transfer.deleteRequest;

                          const isSelected = selectedTransfers.includes(transfer.id);

                          return (
                            <tr key={transfer.id} className={isSelected ? 'table-active' : ''}>
                              {isAdmin && (
                                <td className="text-center align-middle">
                                  <div className="form-check mb-0">
                                    <input
                                      className="form-check-input"
                                      type="checkbox"
                                      checked={isSelected}
                                      onChange={() => toggleTransferSelection(transfer.id)}
                                      aria-label="Transfer seç"
                                    />
                                  </div>
                                </td>
                              )}
                              <td className="text-center align-middle">
                                <span className="badge bg-dark d-block">#{transfer.id}</span>
                                <span
                                  className={`badge d-block mt-1 ${
                                    (transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY'
                                      ? 'bg-info text-dark'
                                      : 'bg-secondary'
                                  }`}
                                  title={
                                    (transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY'
                                      ? 'Müşteri Sevkiyatı'
                                      : 'Depo Transferi'
                                  }
                                >
                                  {(transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY'
                                    ? 'Müşteri'
                                    : 'Depo'}
                                </span>
                              </td>
                              <td className="align-middle">
                                <div className="small">
                                  <div className="fw-bold text-nowrap">
                                    {formatDateInTurkeyTimezone(transfer.transferDate, {
                                      year: 'numeric',
                                      month: '2-digit',
                                      day: '2-digit',
                                    })}
                                  </div>
                                  <div className="text-muted text-nowrap">
                                    {formatDateInTurkeyTimezone(transfer.transferDate, {
                                      hour: '2-digit',
                                      minute: '2-digit',
                                    })}
                                  </div>
                                </div>
                              </td>
                              <td className="align-middle">
                                <div className="text-wrap text-break" style={wrapTextStyle}>
                                  {transferItemsPreview.length === 0 ? (
                                    <small className="text-muted">Ürün bilgisi yok</small>
                                  ) : (
                                    <>
                                      {transferItemsPreview.slice(0, 3).map((item, idx) => (
                                        <div
                                          key={`${transfer.id}-${item.product?.id || idx}`}
                                          className="d-flex justify-content-between align-items-center mb-1"
                                        >
                                          <div className="me-2 overflow-hidden">
                                            <div
                                              className="fw-bold small text-break"
                                              style={wrapTextStyle}
                                              title={item.product?.name || '-'}
                                            >
                                              {item.product?.name || '-'}
                                            </div>
                                            <small
                                              className="text-muted text-break d-block"
                                              style={wrapTextStyle}
                                              title={item.product?.sku || '-'}
                                            >
                                              {item.product?.sku || '-'}
                                            </small>
                                          </div>
                                          <span className="badge bg-light text-dark">{item.quantity}</span>
                                        </div>
                                      ))}
                                      {transferItemsPreview.length > 3 && (
                                        <small className="text-muted">
                                          + {transferItemsPreview.length - 3} ürün daha
                                        </small>
                                      )}
                                    </>
                                  )}
                                  {transfer.createdBy && (
                                    <small className="text-muted d-block mt-1">
                                      <i className="fas fa-user me-1"></i>
                                      {transfer.createdBy}
                                    </small>
                                  )}
                                </div>
                              </td>
                              <td className="align-middle">
                                <div className="d-flex align-items-center">
                                  <div
                                    className="bg-danger bg-opacity-10 rounded-circle p-1 me-1 me-sm-2 flex-shrink-0 d-none d-sm-flex"
                                    style={{
                                      width: '30px',
                                      height: '30px',
                                      alignItems: 'center',
                                      justifyContent: 'center',
                                    }}
                                  >
                                    <i className="fas fa-warehouse text-danger fa-sm"></i>
                                  </div>
                                  <div className="small overflow-hidden w-100">
                                    <div
                                      className="fw-bold text-break"
                                      style={wrapTextStyle}
                                      title={transfer.sourceWarehouse?.name}
                                    >
                                      <i className="fas fa-warehouse text-danger fa-xs me-1 d-inline d-sm-none"></i>
                                      {transfer.sourceWarehouse?.name}
                                    </div>
                                    <small
                                      className="text-muted d-block text-break"
                                      style={wrapTextStyle}
                                      title={transfer.sourceWarehouse?.location}
                                    >
                                      {transfer.sourceWarehouse?.location}
                                    </small>
                                  </div>
                                </div>
                              </td>
                              <td className="align-middle">
                                <div className="d-flex align-items-center">
                                  <div
                                    className={`bg-${(transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY' ? 'info' : 'success'} bg-opacity-10 rounded-circle p-1 me-1 me-sm-2 flex-shrink-0 d-none d-sm-flex`}
                                    style={{
                                      width: '30px',
                                      height: '30px',
                                      alignItems: 'center',
                                      justifyContent: 'center',
                                    }}
                                  >
                                    <i
                                      className={`fas ${
                                        (transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY'
                                          ? 'fa-user-tag text-info'
                                          : 'fa-warehouse text-success'
                                      } fa-sm`}
                                    ></i>
                                  </div>
                                  <div className="small overflow-hidden w-100">
                                    {(transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY' ? (
                                      <>
                                        <div
                                          className="fw-bold text-break"
                                          style={wrapTextStyle}
                                          title={transfer.customerFullName}
                                        >
                                          <i className="fas fa-user-tag text-info fa-xs me-1 d-inline d-sm-none"></i>
                                          {transfer.customerFullName}
                                          {transfer.customerId && (
                                            <i
                                              className="fas fa-user-check text-success ms-1"
                                              title={`E-ticaret kaydı eşleşti${transfer.linkedCustomer?.email ? `: ${transfer.linkedCustomer.email}` : ''}`}
                                            ></i>
                                          )}
                                        </div>
                                        <small
                                          className="text-muted d-block text-break"
                                          style={wrapTextStyle}
                                          title={transfer.customerPhone}
                                        >
                                          <i className="fas fa-phone me-1"></i>
                                          {transfer.customerPhone || '-'}
                                        </small>
                                        <small
                                          className="text-muted d-block text-break"
                                          style={wrapTextStyle}
                                          title={transfer.customerAddress}
                                        >
                                          <i className="fas fa-map-marker-alt me-1"></i>
                                          {transfer.customerAddress || '-'}
                                        </small>
                                      </>
                                    ) : (
                                      <>
                                        <div
                                          className="fw-bold text-break"
                                          style={wrapTextStyle}
                                          title={transfer.destinationWarehouse?.name}
                                        >
                                          <i className="fas fa-warehouse text-success fa-xs me-1 d-inline d-sm-none"></i>
                                          {transfer.destinationWarehouse?.name}
                                        </div>
                                        <small
                                          className="text-muted d-block text-break"
                                          style={wrapTextStyle}
                                          title={transfer.destinationWarehouse?.location}
                                        >
                                          {transfer.destinationWarehouse?.location}
                                        </small>
                                      </>
                                    )}
                                  </div>
                                </div>
                              </td>
                              <td className="text-center align-middle">
                                <span className="badge bg-primary rounded-pill">{totalQuantity}</span>
                              </td>
                              {/* Driver column - show on tablet and above */}
                              <td className="align-middle d-none d-md-table-cell">
                                {/* Taşıyıcısı girilmemiş çıkışlar burada görünmezse hiç
                                    tamamlanmazlar: bu sütun zaten şoföre bakılan yer. */}
                                {transfer.carrierPending ? (
                                  <div className="small">
                                    <span className="badge rounded-pill bg-warning-subtle text-warning-emphasis border border-warning-subtle">
                                      <i className="fas fa-user-clock me-1"></i>
                                      Taşıyıcı bekliyor
                                    </span>
                                    {transfer.handoverToName && (
                                      <div
                                        className="text-muted mt-1 text-break"
                                        style={wrapTextStyle}
                                        title={`Servise teslim: ${transfer.handoverToName}`}
                                      >
                                        <i className="fas fa-truck-ramp-box me-1"></i>
                                        {transfer.handoverToName}
                                      </div>
                                    )}
                                  </div>
                                ) : (
                                  <div className="small overflow-hidden text-break" style={wrapTextStyle}>
                                    <div
                                      className="fw-bold text-break"
                                      style={wrapTextStyle}
                                      title={transfer.driverName}
                                    >
                                      {transfer.driverName}
                                    </div>
                                    <div
                                      className="text-muted text-break"
                                      style={wrapTextStyle}
                                      title={transfer.driverPhone}
                                    >
                                      <i className="fas fa-phone me-1"></i>
                                      {transfer.driverPhone}
                                    </div>
                                  </div>
                                )}
                              </td>
                              {/* Plate column - show on desktop */}
                              <td className="text-center align-middle d-none d-lg-table-cell">
                                {transfer.carrierPending ? (
                                  <span className="text-muted small">—</span>
                                ) : (
                                  <span
                                    className="badge bg-secondary text-truncate d-block mx-auto"
                                    style={{ maxWidth: '100%' }}
                                    title={transfer.vehiclePlate}
                                  >
                                    {transfer.vehiclePlate}
                                  </span>
                                )}
                              </td>
                              <td className="text-center align-middle">
                                <span className={`badge bg-${status.class} d-block py-2 mb-1`}>
                                  <i className={`fas fa-${status.icon} me-1`}></i>
                                  <span className="small">{status.label}</span>
                                </span>
                                {/* İade sevkiyatı iptal etmiyor; durum COMPLETED kalıyor.
                                    Rozet olmasa tamamı geri gelmiş bir sevkiyat listede
                                    başarıyla teslim edilmiş gibi okunurdu. */}
                                {transfer.returnedQuantity > 0 && (
                                  <span
                                    className={`badge rounded-pill d-block mb-1 ${
                                      transfer.returnedQuantity >= totalQuantity
                                        ? 'bg-danger-subtle text-danger-emphasis border border-danger-subtle'
                                        : 'bg-warning-subtle text-warning-emphasis border border-warning-subtle'
                                    }`}
                                    title={`${transfer.returnedQuantity} / ${totalQuantity} adet depoya geri alındı`}
                                  >
                                    <i className="fas fa-rotate-left me-1"></i>
                                    <span className="small">
                                      {transfer.returnedQuantity >= totalQuantity
                                        ? 'İade edildi'
                                        : `Kısmen iade (${transfer.returnedQuantity})`}
                                    </span>
                                  </span>
                                )}
                                {plan && (
                                  <small
                                    className="d-block text-muted mt-1"
                                    title={`Planlanan teslim: ${formatDateInTurkeyTimezone(transfer.scheduledDeliveryAt, { year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })}. Stok teslimat tamamlanınca düşer.`}
                                  >
                                    <i className="fas fa-calendar-day me-1"></i>
                                    {formatDateInTurkeyTimezone(transfer.scheduledDeliveryAt, {
                                      day: '2-digit',
                                      month: '2-digit',
                                    })}
                                  </small>
                                )}
                                {transfer.completedDate && (
                                  <small
                                    className="d-block text-success mt-1"
                                    title={`Tamamlanma Tarihi: ${formatDateInTurkeyTimezone(transfer.completedDate, { year: 'numeric', month: '2-digit', day: '2-digit' })}`}
                                  >
                                    <i className="fas fa-check-circle me-1"></i>
                                    <span className="d-none d-md-inline">Tamamlandı: </span>
                                    {formatDateInTurkeyTimezone(transfer.completedDate, {
                                      day: '2-digit',
                                      month: '2-digit',
                                    })}
                                  </small>
                                )}
                                {transfer.cancelledDate && (
                                  <small
                                    className="d-block text-danger mt-1"
                                    title={`İptal Tarihi: ${formatDateInTurkeyTimezone(transfer.cancelledDate, { year: 'numeric', month: '2-digit', day: '2-digit' })}`}
                                  >
                                    <i className="fas fa-times-circle me-1"></i>
                                    <span className="d-none d-md-inline">İptal: </span>
                                    {formatDateInTurkeyTimezone(transfer.cancelledDate, {
                                      day: '2-digit',
                                      month: '2-digit',
                                    })}
                                  </small>
                                )}
                                {awaitingApproval && (
                                  <small className="d-block text-warning mt-1">
                                    <i className="fas fa-hourglass-half me-1"></i>
                                    {isDeleteRequest ? 'Silme Onayı Bekleniyor' : 'Onay Bekleniyor'}
                                  </small>
                                )}
                                {approvalRejected && (
                                  <small
                                    className="d-block text-danger mt-1 text-break"
                                    style={wrapTextStyle}
                                    title={transfer.approvalNote || 'Onay reddedildi'}
                                  >
                                    <i className="fas fa-times-circle me-1"></i>
                                    Onay Reddedildi
                                  </small>
                                )}
                                {(transfer.approvalStatus || '').toUpperCase() === 'APPROVED' &&
                                  transfer.approvalDecisionBy && (
                                    <small className="d-block text-muted mt-1">
                                      Onaylayan: {transfer.approvalDecisionBy}
                                    </small>
                                  )}
                              </td>
                              <td className="text-center align-middle" style={{ padding: '6px' }}>
                                <div className="d-flex flex-column gap-1">
                                  {/* Teslimat makbuzu: makbuz varsa listeden doğrudan PDF
                                      iner, yoksa düzenlemek için detay açılır. */}
                                  {(() => {
                                    const receipt = transferReceipts[transfer.id];
                                    if (!receipt) {
                                      return (
                                        <button
                                          className="btn btn-sm btn-outline-secondary w-100 py-1 px-2"
                                          style={{
                                            fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                            whiteSpace: 'nowrap',
                                          }}
                                          onClick={() =>
                                            openTransferDetailModal(transfer, { focusReceipt: true })
                                          }
                                          title="Bu sevkiyat için makbuz düzenlenmemiş — detaydan düzenleyin"
                                        >
                                          <i className="fas fa-file-circle-plus me-1"></i>
                                          Makbuz
                                        </button>
                                      );
                                    }
                                    // İmzalı nüshası dönmemiş makbuz uyarı renginde durur.
                                    // Tek ayırt edici işaret küçücük bir renk noktasıydı,
                                    // yani hangi teslimatın evrağı eksik olduğunu görmek
                                    // için satırları tek tek hover'lamak gerekiyordu —
                                    // oysa takip edilen şey tam olarak bu.
                                    return (
                                      <button
                                        className={`btn btn-sm w-100 py-1 px-2 position-relative ${
                                          receipt.signedCopyOnFile
                                            ? 'btn-outline-primary'
                                            : 'btn-outline-warning'
                                        }`}
                                        style={{
                                          fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                          whiteSpace: 'nowrap',
                                        }}
                                        onClick={() =>
                                          downloadTransferReceiptPdf(transfer.id, receipt.receiptNo)
                                        }
                                        title={`${receipt.receiptNo} — PDF indir${
                                          receipt.signedCopyOnFile
                                            ? ' (imzalı nüsha yüklendi)'
                                            : ' (imzalı nüsha bekleniyor)'
                                        }`}
                                      >
                                        <i className="fas fa-file-pdf me-1"></i>
                                        Makbuz
                                        <span
                                          className={`position-absolute top-0 start-100 translate-middle p-1 border border-light rounded-circle ${
                                            receipt.signedCopyOnFile ? 'bg-success' : 'bg-warning'
                                          }`}
                                        >
                                          <span className="visually-hidden">
                                            {receipt.signedCopyOnFile
                                              ? 'İmzalı nüsha var'
                                              : 'İmzalı nüsha bekleniyor'}
                                          </span>
                                        </span>
                                      </button>
                                    );
                                  })()}
                                  {transfer.status === 'PENDING' &&
                                    (awaitingApproval ? (
                                      <div className="d-flex flex-column gap-2">
                                        <span
                                          className={`badge ${isDeleteRequest ? 'bg-dark' : 'bg-warning text-dark'}`}
                                        >
                                          <i className="fas fa-hourglass-half me-1"></i>
                                          {isDeleteRequest ? 'Silme Onayı Bekleniyor' : 'Onay Bekleniyor'}
                                        </span>
                                        {isAdmin && (
                                          <button
                                            className="btn btn-sm btn-outline-primary"
                                            onClick={() => setShowApprovalModal(true)}
                                          >
                                            <i className="fas fa-tasks me-1"></i>
                                            Onayları Aç
                                          </button>
                                        )}
                                      </div>
                                    ) : (
                                      <>
                                        <button
                                          className="btn btn-sm btn-info w-100 py-1 px-2"
                                          style={{
                                            fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                            whiteSpace: 'nowrap',
                                          }}
                                          onClick={() => {
                                            setConfirmModal({
                                              show: true,
                                              title: 'Transferi Yola Çıkart',
                                              message:
                                                'Transfer yola çıkartılacak ve stok rezerve edilecek. Onaylıyor musunuz?',
                                              confirmText: 'Evet, Yola Çıkar',
                                              confirmVariant: 'info',
                                              icon: 'truck',
                                              onConfirm: () => {
                                                setConfirmModal({ show: false });
                                                handleTransferStatusChange(transfer.id, 'start');
                                              },
                                            });
                                          }}
                                          title="Transfer yola çıkartılacak"
                                        >
                                          <i className="fas fa-truck me-1"></i>
                                          <span className="d-none d-sm-inline">Yola Çıkar</span>
                                          <span className="d-inline d-sm-none">Yola</span>
                                        </button>
                                        <button
                                          className="btn btn-sm btn-success w-100 py-1 px-2"
                                          style={{
                                            fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                            whiteSpace: 'nowrap',
                                          }}
                                          onClick={() =>
                                            openCompletionFlow(
                                              transfer,
                                              'Transfer direkt tamamlanacak ve stok kaynak depodan düşülecek. Onaylıyor musunuz?'
                                            )
                                          }
                                          title="Transfer direkt tamamlanacak"
                                        >
                                          <i className="fas fa-check me-1"></i>
                                          Tamamla
                                        </button>
                                        <button
                                          className="btn btn-sm btn-danger w-100 py-1 px-2"
                                          style={{
                                            fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                            whiteSpace: 'nowrap',
                                          }}
                                          onClick={() => {
                                            setCancellationModal({
                                              show: true,
                                              transferId: transfer.id,
                                              reason: '',
                                            });
                                          }}
                                          title="Transferi iptal et"
                                        >
                                          <i className="fas fa-ban me-1"></i>
                                          İptal
                                        </button>
                                      </>
                                    ))}
                                  {transfer.status === 'IN_TRANSIT' && (
                                    <>
                                      {/* Planlı teslimatın kapanışı listeden yapılmıyor.
                                          Genel "Tamamla" yalnızca stoğu düşürür; planlı
                                          çıkışta teslim alanın adı da aynı işlemde
                                          makbuza yazılmalı, yoksa stok hareketi var ama
                                          malı kimin aldığı yazmayan bir kayıt kalır.
                                          Düğme bu yüzden makbuz paneline götürüyor. */}
                                      {plan ? (
                                        <button
                                          className="btn btn-sm btn-success w-100 py-1 px-2"
                                          style={{
                                            fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                            whiteSpace: 'nowrap',
                                          }}
                                          onClick={() =>
                                            openTransferDetailModal(transfer, { focusReceipt: true })
                                          }
                                          title="Teslim alan bilgisini girin; stok o adımda düşer"
                                        >
                                          <i className="fas fa-box-open me-1"></i>
                                          <span className="d-none d-sm-inline">Teslimatı Tamamla</span>
                                          <span className="d-inline d-sm-none">Teslim</span>
                                        </button>
                                      ) : (
                                        <button
                                          className="btn btn-sm btn-success w-100 py-1 px-2"
                                          style={{
                                            fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                            whiteSpace: 'nowrap',
                                          }}
                                          onClick={() =>
                                            openCompletionFlow(
                                              transfer,
                                              'Transfer tamamlanacak ve stok rezervasyonu kapatılacak. Onaylıyor musunuz?'
                                            )
                                          }
                                          title="Transferi tamamla ve stok taşı"
                                        >
                                          <i className="fas fa-check-double me-1"></i>
                                          Tamamla
                                        </button>
                                      )}
                                      <button
                                        className="btn btn-sm btn-warning w-100 py-1 px-2"
                                        style={{
                                          fontSize: 'clamp(0.7rem, 2vw, 0.8rem)',
                                          whiteSpace: 'nowrap',
                                        }}
                                        onClick={() => {
                                          setCancellationModal({
                                            show: true,
                                            transferId: transfer.id,
                                            reason: '',
                                          });
                                        }}
                                        title="Transferi iptal et ve rezervasyonu kaldır"
                                      >
                                        <i className="fas fa-ban me-1"></i>
                                        <span className="d-none d-sm-inline">İptal Et</span>
                                        <span className="d-inline d-sm-none">İptal</span>
                                      </button>
                                    </>
                                  )}
                                  <button
                                    className="btn btn-sm btn-outline-danger w-100 py-1 px-2"
                                    style={{ fontSize: 'clamp(0.7rem, 2vw, 0.8rem)', whiteSpace: 'nowrap' }}
                                    onClick={() => handleDeleteTransfer(transfer.id, transfer.status)}
                                    title="Transfer kaydını sil"
                                  >
                                    <i className="fas fa-trash me-1"></i>
                                    Sil
                                  </button>
                                  {transfer.status === 'CANCELLED' && transfer.cancellationReason && (
                                    <button
                                      className="btn btn-sm btn-outline-danger w-100 py-1 px-2"
                                      style={{ fontSize: 'clamp(0.7rem, 2vw, 0.8rem)', whiteSpace: 'nowrap' }}
                                      onClick={() =>
                                        setNotesModal({
                                          show: true,
                                          notes: transfer.cancellationReason,
                                          transferId: transfer.id,
                                          title: 'İptal Nedeni',
                                        })
                                      }
                                      title="İptal nedenini görüntüle"
                                    >
                                      <i className="fas fa-exclamation-circle me-1"></i>
                                      <span className="d-none d-sm-inline">İptal Nedeni</span>
                                      <span className="d-inline d-sm-none">Neden</span>
                                    </button>
                                  )}
                                  {transfer.notes && (
                                    <button
                                      className="btn btn-sm btn-outline-secondary w-100 py-1 px-2"
                                      style={{ fontSize: 'clamp(0.7rem, 2vw, 0.8rem)', whiteSpace: 'nowrap' }}
                                      onClick={() =>
                                        setNotesModal({
                                          show: true,
                                          notes: transfer.notes,
                                          transferId: transfer.id,
                                          title: 'Transfer Notları',
                                        })
                                      }
                                      title="Notları görüntüle"
                                    >
                                      <i className="fas fa-sticky-note me-1"></i>
                                      Notlar
                                    </button>
                                  )}
                                  {approvalRejected && transfer.approvalNote && (
                                    <button
                                      className="btn btn-sm btn-outline-danger w-100 py-1 px-2"
                                      style={{ fontSize: 'clamp(0.7rem, 2vw, 0.8rem)', whiteSpace: 'nowrap' }}
                                      onClick={() =>
                                        setNotesModal({
                                          show: true,
                                          notes: transfer.approvalNote,
                                          transferId: transfer.id,
                                          title: 'Onay Red Notu',
                                        })
                                      }
                                      title="Onay reddetme notunu görüntüle"
                                    >
                                      <i className="fas fa-exclamation-circle me-1"></i>
                                      Onay Notu
                                    </button>
                                  )}
                                  {transfer.completionNote && (
                                    <button
                                      className="btn btn-sm btn-outline-success w-100 py-1 px-2"
                                      style={{ fontSize: 'clamp(0.7rem, 2vw, 0.8rem)', whiteSpace: 'nowrap' }}
                                      onClick={() =>
                                        setNotesModal({
                                          show: true,
                                          notes: transfer.completionNote,
                                          transferId: transfer.id,
                                          title: 'Tamamlama Notu',
                                        })
                                      }
                                      title="Tamamlama notunu görüntüle"
                                    >
                                      <i className="fas fa-clipboard-check me-1"></i>
                                      Tamamlama
                                    </button>
                                  )}
                                  {isAdmin && (
                                    <button
                                      className="btn btn-sm btn-outline-secondary w-100 py-1 px-2"
                                      style={{ fontSize: 'clamp(0.7rem, 2vw, 0.8rem)', whiteSpace: 'nowrap' }}
                                      onClick={() =>
                                        setAuditModal({
                                          show: true,
                                          entityType: 'StockTransfer',
                                          entityId: transfer.id,
                                        })
                                      }
                                      title="Hareket Geçmişi"
                                    >
                                      <i className="fas fa-history me-1"></i>
                                      Hareketler
                                    </button>
                                  )}
                                  <button
                                    className="btn btn-sm btn-outline-primary w-100 py-1 px-2"
                                    style={{ fontSize: 'clamp(0.7rem, 2vw, 0.8rem)', whiteSpace: 'nowrap' }}
                                    onClick={() => openTransferDetailModal(transfer)}
                                    title="Transfer detaylarını görüntüle"
                                  >
                                    <i className="fas fa-eye me-1"></i>
                                    Detay
                                  </button>
                                </div>
                              </td>
                            </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>

                  {/* Mobile Card View for Transfers */}
                  <div className="breakpoint-1155-mobile">
                    <div className="d-flex flex-column gap-3 p-3">
                      {transfers.map((transfer) => {
                        const transferItemsPreview = getTransferItemsList(transfer);
                        const totalQuantity = getTransferTotalQuantity(transfer);
                        const awaitingApproval = (transfer.approvalStatus || '').toUpperCase() === 'PENDING';
                        const approvalRejected = (transfer.approvalStatus || '').toUpperCase() === 'REJECTED';
                        const isSelected = selectedTransfers.includes(transfer.id);
                        const routeLabel =
                          (transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY'
                            ? `${transfer.sourceWarehouse?.name || '-'} → ${transfer.customerFullName || 'Müşteri'}`
                            : `${transfer.sourceWarehouse?.name || '-'} → ${transfer.destinationWarehouse?.name || '-'}`;
                        const transferDateFull = formatDateInTurkeyTimezone(transfer.transferDate, {
                          year: 'numeric',
                          month: '2-digit',
                          day: '2-digit',
                          hour: '2-digit',
                          minute: '2-digit',
                        });

                        return (
                          <div
                            key={transfer.id}
                            className={`transfer-mobile-card card border-0 shadow-sm ${isSelected ? 'is-selected' : ''}`}
                          >
                            <div className="card-body p-3">
                              {(() => {
                                return (
                                  <>
                                    <div className="transfer-mobile-card__header mb-2 d-flex justify-content-between align-items-center">
                                      {/* Left block: Transfer + Route */}
                                      <div className="d-flex flex-column">
                                        <div className="transfer-mobile-card__title">
                                          Transfer {transfer.id}
                                        </div>
                                        <div className="text-muted small mb-2 mt-2">{routeLabel}</div>
                                      </div>

                                      {/* Right block: Modern Checkbox */}
                                      {isAdmin && (
                                        <div className="custom-select-checkbox d-flex align-items-center">
                                          <input
                                            className="custom-checkbox"
                                            type="checkbox"
                                            checked={isSelected}
                                            onChange={() => toggleTransferSelection(transfer.id)}
                                            aria-label="Transfer seç"
                                          />
                                          <label className="small text-muted ms-2">Seç</label>
                                        </div>
                                      )}
                                    </div>

                                    {/* Date + Type + Status */}
                                    <div className="transfer-mobile-card__badges d-flex justify-content-between align-items-center gap-3 mb-3">
                                      <small className="text-muted flex-grow-1 d-flex align-items-center gap-2">
                                        <i className="fas fa-calendar"></i>
                                        <span className="date-text">{transferDateFull}</span>
                                      </small>

                                      <div className="d-flex flex-column align-items-end gap-2">
                                        <span className="transfer-type-pill text-end">
                                          <i className="fas fa-route me-2"></i>
                                          {getTransferTypeLabel(transfer.transferType)}
                                        </span>
                                        <span
                                          className={`mobile-chip badge bg-${getTransferStatusMeta(transfer.status).bootstrap} text-end`}
                                        >
                                          <i
                                            className={`fas fa-${getTransferStatusMeta(transfer.status).icon} me-2`}
                                          ></i>
                                          {getTransferStatusMeta(transfer.status).label}
                                        </span>
                                      </div>
                                    </div>
                                  </>
                                );
                              })()}
                              {/* Products */}
                              {transferItemsPreview.length > 0 && (
                                <div className="mb-3">
                                  <div className="small fw-bold mb-2 text-uppercase text-muted">
                                    <i className="fas fa-box me-1"></i>
                                    Ürünler ({transferItemsPreview.length})
                                  </div>
                                  <div className="d-flex flex-column gap-2">
                                    {transferItemsPreview.slice(0, 2).map((item, idx) => (
                                      <div
                                        key={`${transfer.id}-${item.product?.id || idx}`}
                                        className="mobile-stat-tile d-grid align-items-center"
                                        style={{
                                          textAlign: 'left',
                                          gridTemplateColumns: '1fr auto',
                                          columnGap: '0.75rem',
                                        }}
                                      >
                                        <div className="d-flex flex-column gap-1">
                                          <div className="fw-semibold small">{item.product?.name || '-'}</div>
                                          <small className="text-muted">{item.product?.sku || '-'}</small>
                                        </div>
                                        <span
                                          className="badge bg-primary d-inline-flex align-items-center justify-content-center"
                                          style={{ minWidth: '3rem' }}
                                        >
                                          {item.quantity}
                                        </span>
                                      </div>
                                    ))}
                                    {transferItemsPreview.length > 2 && (
                                      <small className="text-muted">
                                        + {transferItemsPreview.length - 2} ürün daha
                                      </small>
                                    )}
                                  </div>
                                </div>
                              )}

                              {/* Warehouses */}
                              <div className="row g-2 mb-3 mobile-stat-grid">
                                <div className="col-6">
                                  <div className="mobile-stat-tile" style={{ textAlign: 'left' }}>
                                    <div className="label">
                                      <i className="fas fa-warehouse me-1"></i>
                                      Kaynak
                                    </div>
                                    <div className="value" style={{ fontSize: '0.95rem' }}>
                                      {transfer.sourceWarehouse?.name || '-'}
                                    </div>
                                    <small className="text-muted d-block">
                                      {transfer.sourceWarehouse?.location || ''}
                                    </small>
                                  </div>
                                </div>
                                <div className="col-6">
                                  <div className="mobile-stat-tile" style={{ textAlign: 'left' }}>
                                    <div className="label">
                                      <i
                                        className={`fas ${(transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY' ? 'fa-user-tag' : 'fa-warehouse'} me-1`}
                                      ></i>
                                      Hedef
                                    </div>
                                    {(transfer.transferType || 'WAREHOUSE') === 'CUSTOMER_DELIVERY' ? (
                                      <>
                                        <div className="value" style={{ fontSize: '0.95rem' }}>
                                          {transfer.customerFullName || '-'}
                                        </div>
                                        <small className="text-muted d-block">
                                          {transfer.customerPhone || ''}
                                        </small>
                                      </>
                                    ) : (
                                      <>
                                        <div className="value" style={{ fontSize: '0.95rem' }}>
                                          {transfer.destinationWarehouse?.name || '-'}
                                        </div>
                                        <small className="text-muted d-block">
                                          {transfer.destinationWarehouse?.location || ''}
                                        </small>
                                      </>
                                    )}
                                  </div>
                                </div>
                              </div>

                              {transfer.returnedQuantity > 0 && (
                                <div className="mb-3">
                                  <span
                                    className={`badge rounded-pill ${
                                      transfer.returnedQuantity >= totalQuantity
                                        ? 'bg-danger-subtle text-danger-emphasis border border-danger-subtle'
                                        : 'bg-warning-subtle text-warning-emphasis border border-warning-subtle'
                                    }`}
                                  >
                                    <i className="fas fa-rotate-left me-1"></i>
                                    {transfer.returnedQuantity >= totalQuantity
                                      ? 'Tamamı iade edildi'
                                      : `Kısmen iade edildi (${transfer.returnedQuantity}/${totalQuantity})`}
                                  </span>
                                </div>
                              )}

                              {transfer.carrierPending && (
                                <div className="mb-3">
                                  <span className="badge rounded-pill bg-warning-subtle text-warning-emphasis border border-warning-subtle">
                                    <i className="fas fa-user-clock me-1"></i>
                                    Taşıyıcı bekliyor
                                  </span>
                                  {transfer.handoverToName && (
                                    <div className="small text-muted mt-1">
                                      <i className="fas fa-truck-ramp-box me-1"></i>
                                      Servise teslim: {transfer.handoverToName}
                                    </div>
                                  )}
                                </div>
                              )}

                              {(transfer.driverName || transfer.vehiclePlate) && (
                                <div className="row g-2 mb-3 mobile-stat-grid">
                                  {transfer.driverName && (
                                    <div className="col-6">
                                      <div className="mobile-stat-tile" style={{ textAlign: 'left' }}>
                                        <div className="label">
                                          <i className="fas fa-user me-1"></i>
                                          Şoför
                                        </div>
                                        <div className="value" style={{ fontSize: '0.95rem' }}>
                                          {transfer.driverName}
                                        </div>
                                      </div>
                                    </div>
                                  )}
                                  {transfer.vehiclePlate && (
                                    <div className="col-6">
                                      <div className="mobile-stat-tile" style={{ textAlign: 'left' }}>
                                        <div className="label">
                                          <i className="fas fa-car me-1"></i>
                                          Plaka
                                        </div>
                                        <div className="value" style={{ fontSize: '0.95rem' }}>
                                          {transfer.vehiclePlate}
                                        </div>
                                      </div>
                                    </div>
                                  )}
                                </div>
                              )}

                              <div className="transfer-mobile-card__summary mb-3">
                                <div className="d-flex justify-content-between">
                                  <div>
                                    <div className="small text-muted text-uppercase">Toplam Miktar</div>
                                    <div className="fw-bold">{totalQuantity}</div>
                                  </div>
                                  {transfer.createdBy && (
                                    <div className="text-end">
                                      <div className="small text-muted text-uppercase">Oluşturan</div>
                                      <div className="fw-semibold small">{transfer.createdBy}</div>
                                    </div>
                                  )}
                                </div>
                              </div>

                              <button
                                className="btn btn-outline-primary w-100 mb-2"
                                onClick={() => openTransferDetailModal(transfer)}
                              >
                                <i className="fas fa-eye me-1"></i>
                                Detayı Gör
                              </button>

                              <div className="transfer-mobile-card__primary-actions d-flex justify-content-center gap-3 flex-wrap mb-2">
                                {transfer.status === 'PENDING' && awaitingApproval && (
                                  <div className="w-100 text-center">
                                    <span className="badge bg-warning text-dark d-inline-flex align-items-center justify-content-center w-100 mb-2">
                                      <i className="fas fa-hourglass-half me-2"></i>
                                      Onay Bekleniyor
                                    </span>
                                    {isAdmin && (
                                      <button
                                        className="btn btn-outline-primary w-100"
                                        onClick={() => setShowApprovalModal(true)}
                                      >
                                        <i className="fas fa-tasks me-1"></i>
                                        Onayları Aç
                                      </button>
                                    )}
                                  </div>
                                )}
                                {transfer.status === 'PENDING' && !awaitingApproval && (
                                  <>
                                    <button
                                      className="btn btn-info"
                                      onClick={() => {
                                        setConfirmModal({
                                          show: true,
                                          title: 'Transferi Yola Çıkar',
                                          message:
                                            'Transfer yola çıkarılacak ve stok rezerve edilecek. Onaylıyor musunuz?',
                                          confirmText: 'Evet, Yola Çıkar',
                                          confirmVariant: 'info',
                                          icon: 'truck',
                                          onConfirm: () => {
                                            setConfirmModal({ show: false });
                                            handleTransferStatusChange(transfer.id, 'start');
                                          },
                                        });
                                      }}
                                    >
                                      <i className="fas fa-truck me-1"></i>
                                      Yola Çıkar
                                    </button>
                                    <button
                                      className="btn btn-success"
                                      onClick={() =>
                                        openCompletionFlow(
                                          transfer,
                                          'Transfer direkt tamamlanacak ve stok kaynak depodan düşülecek. Onaylıyor musunuz?'
                                        )
                                      }
                                    >
                                      <i className="fas fa-check me-1"></i>
                                      Tamamla
                                    </button>
                                    <button
                                      className="btn btn-danger"
                                      onClick={() =>
                                        setCancellationModal({
                                          show: true,
                                          transferId: transfer.id,
                                          reason: '',
                                        })
                                      }
                                    >
                                      <i className="fas fa-ban me-1"></i>
                                      İptal
                                    </button>
                                  </>
                                )}
                                {transfer.status === 'IN_TRANSIT' && (
                                  <>
                                    <button
                                      className="btn btn-success"
                                      onClick={() =>
                                        openCompletionFlow(
                                          transfer,
                                          'Transfer tamamlanacak ve stok rezervasyonu kapatılacak. Onaylıyor musunuz?'
                                        )
                                      }
                                    >
                                      <i className="fas fa-check-double me-1"></i>
                                      Tamamla
                                    </button>
                                    <button
                                      className="btn btn-warning"
                                      onClick={() =>
                                        setCancellationModal({
                                          show: true,
                                          transferId: transfer.id,
                                          reason: '',
                                        })
                                      }
                                    >
                                      <i className="fas fa-ban me-1"></i>
                                      İptal Et
                                    </button>
                                  </>
                                )}
                                {transfer.status === 'CANCELLED' && transfer.cancellationReason && (
                                  <button
                                    className="btn btn-outline-danger w-100"
                                    onClick={() =>
                                      setNotesModal({
                                        show: true,
                                        notes: transfer.cancellationReason,
                                        transferId: transfer.id,
                                        title: 'İptal Nedeni',
                                      })
                                    }
                                  >
                                    <i className="fas fa-exclamation-circle me-1"></i>
                                    İptal Nedeni
                                  </button>
                                )}
                                {approvalRejected && transfer.approvalNote && (
                                  <button
                                    className="btn btn-outline-danger w-100"
                                    onClick={() =>
                                      setNotesModal({
                                        show: true,
                                        notes: transfer.approvalNote,
                                        transferId: transfer.id,
                                        title: 'Onay Red Notu',
                                      })
                                    }
                                  >
                                    <i className="fas fa-exclamation-circle me-1"></i>
                                    Onay Notu
                                  </button>
                                )}
                              </div>

                              <div className="transfer-mobile-card__actions d-flex justify-content-center gap-3 flex-wrap mt-2">
                                {transfer.notes && (
                                  <button
                                    className="btn btn-outline-secondary mobile-action-btn"
                                    onClick={() =>
                                      setNotesModal({
                                        show: true,
                                        notes: transfer.notes,
                                        transferId: transfer.id,
                                        title: 'Transfer Notu',
                                      })
                                    }
                                    title="Transfer notunu aç"
                                  >
                                    <i className="fas fa-sticky-note"></i>
                                  </button>
                                )}
                                {transfer.completionNote && (
                                  <button
                                    className="btn btn-outline-success mobile-action-btn"
                                    onClick={() =>
                                      setNotesModal({
                                        show: true,
                                        notes: transfer.completionNote,
                                        transferId: transfer.id,
                                        title: 'Tamamlama Notu',
                                      })
                                    }
                                    title="Tamamlama notunu aç"
                                  >
                                    <i className="fas fa-clipboard-check"></i>
                                  </button>
                                )}
                                {isAdmin && (
                                  <button
                                    className="btn btn-outline-secondary mobile-action-btn"
                                    onClick={() =>
                                      setAuditModal({
                                        show: true,
                                        entityType: 'StockTransfer',
                                        entityId: transfer.id,
                                      })
                                    }
                                    title="Hareket geçmişi"
                                  >
                                    <i className="fas fa-history"></i>
                                  </button>
                                )}
                                <button
                                  className="btn btn-outline-danger mobile-action-btn"
                                  onClick={() => handleDeleteTransfer(transfer.id, transfer.status)}
                                  title="Transferi sil"
                                >
                                  <i className="fas fa-trash"></i>
                                </button>
                              </div>
                            </div>
                          </div>
                        );
                      })}
                    </div>
                  </div>

                  <div className="d-flex justify-content-between align-items-center px-3 py-3 flex-wrap gap-2">
                    <small className="text-muted">
                      Gösterilen kayıt: {transfers.length}/{totalTransfers || transfers.length}
                    </small>
                    <PaginationControls
                      page={transferPage}
                      totalPages={transferTotalPages}
                      onPageChange={handleTransferPageChange}
                    />
                  </div>
                </>
              )}
            </div>
          </div>
        </div>
      )}

      {/* Confirmation Modal */}
      <ConfirmModal
        show={confirmModal.show}
        title={confirmModal.title}
        message={confirmModal.message}
        confirmText={confirmModal.confirmText}
        cancelText="İptal"
        confirmVariant={confirmModal.confirmVariant}
        icon={confirmModal.icon}
        onConfirm={confirmModal.onConfirm}
        onCancel={() => setConfirmModal({ show: false })}
      />

      {/* Error Modal */}
      <ConfirmModal
        show={errorModal.show}
        title={errorModal.title}
        message={errorModal.message}
        confirmText="Tamam"
        cancelText={null}
        confirmVariant="danger"
        icon="exclamation-triangle"
        onConfirm={() => setErrorModal({ show: false, title: '', message: '' })}
        onCancel={() => setErrorModal({ show: false, title: '', message: '' })}
      />

      {/* Error Details Modal */}
      {errorDetailsModal.show && (
        <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(0,0,0,0.5)' }}>
          <div className="modal-dialog modal-lg">
            <div className="modal-content">
              <div className="modal-header bg-danger text-white">
                <h5 className="modal-title">
                  <i className="fas fa-exclamation-triangle me-2"></i>
                  {errorDetailsModal.title}
                </h5>
                <button
                  type="button"
                  className="btn-close btn-close-white"
                  onClick={() => setErrorDetailsModal({ show: false, title: '', errors: [] })}
                ></button>
              </div>
              <div className="modal-body">
                <div className="alert alert-warning">
                  <i className="fas fa-info-circle me-2"></i>
                  Aşağıdaki {errorDetailsModal.errors.length} kayıt silinemedi.
                </div>
                <div className="list-group" style={{ maxHeight: '400px', overflowY: 'auto' }}>
                  {errorDetailsModal.errors.map((error, index) => (
                    <div key={index} className="list-group-item border-start border-danger border-3">
                      <div className="d-flex flex-column gap-2">
                        <div className="fw-bold text-danger">
                          <i className={`fas ${error.transferInfo ? 'fa-truck' : 'fa-box'} me-2`}></i>
                          {error.transferInfo ||
                            error.stockInfo ||
                            `#${error.transferId || error.stockId || index + 1}`}
                        </div>
                        {error.sku && (
                          <div className="text-muted">
                            <strong>Stok Kodu:</strong>{' '}
                            <span className="badge bg-secondary">{error.sku}</span>
                          </div>
                        )}
                        <div className="text-danger mt-1">
                          <strong>Hata:</strong> {error.error}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
              <div className="modal-footer">
                <button
                  type="button"
                  className="btn btn-secondary"
                  onClick={() => setErrorDetailsModal({ show: false, title: '', errors: [] })}
                >
                  Kapat
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Notes Modal */}
      <NotesModal
        show={notesModal.show}
        notes={notesModal.notes}
        title={notesModal.title}
        transferId={notesModal.transferId}
        onClose={() => setNotesModal({ show: false, notes: '', transferId: null, title: '' })}
      />

      {/* Cancellation Reason Modal */}
      {cancellationModal.show && (
        <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(0,0,0,0.5)' }}>
          <div className="modal-dialog modal-dialog-centered">
            <div className="modal-content">
              <div className="modal-header bg-danger text-white">
                <h5 className="modal-title">
                  <i className="fas fa-ban me-2"></i>
                  Transferi İptal Et
                </h5>
                <button
                  type="button"
                  className="btn-close btn-close-white"
                  onClick={() => setCancellationModal({ show: false, transferId: null, reason: '' })}
                ></button>
              </div>
              <div className="modal-body">
                <div className="alert alert-warning">
                  <i className="fas fa-exclamation-triangle me-2"></i>
                  Transfer iptal edilecek. Bu işlem geri alınamaz.
                </div>
                <div className="mb-3">
                  <label htmlFor="cancellationReason" className="form-label">
                    <i className="fas fa-comment-alt me-1"></i>
                    İptal Nedeni <span className="text-muted">(Opsiyonel)</span>
                  </label>
                  <textarea
                    id="cancellationReason"
                    className="form-control"
                    rows="4"
                    value={cancellationModal.reason}
                    onChange={(e) => setCancellationModal({ ...cancellationModal, reason: e.target.value })}
                    placeholder="İptal nedenini buraya yazabilirsiniz..."
                    maxLength="500"
                  />
                  <small className="text-muted">{cancellationModal.reason.length}/500 karakter</small>
                </div>
              </div>
              <div className="modal-footer">
                <button
                  type="button"
                  className="btn btn-secondary"
                  onClick={() => setCancellationModal({ show: false, transferId: null, reason: '' })}
                >
                  <i className="fas fa-times me-2"></i>
                  Vazgeç
                </button>
                <button
                  type="button"
                  className="btn btn-danger"
                  onClick={() => {
                    handleTransferStatusChange(
                      cancellationModal.transferId,
                      'cancel',
                      cancellationModal.reason.trim()
                        ? { cancellationReason: cancellationModal.reason.trim() }
                        : undefined
                    );
                    setCancellationModal({ show: false, transferId: null, reason: '' });
                  }}
                >
                  <i className="fas fa-ban me-2"></i>
                  İptal Et
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {completionModal.show && (
        <div className="modal show d-block" tabIndex="-1" style={{ backgroundColor: 'rgba(0,0,0,0.5)' }}>
          <div className="modal-dialog modal-dialog-centered">
            <div className="modal-content">
              <div className="modal-header bg-success text-white">
                <h5 className="modal-title">
                  <i className="fas fa-clipboard-check me-2"></i>
                  Tamamlama Notu
                </h5>
                <button
                  type="button"
                  className="btn-close btn-close-white"
                  onClick={() =>
                    setCompletionModal({
                      show: false,
                      transferId: null,
                      note: '',
                      message: '',
                      transfer: null,
                    })
                  }
                ></button>
              </div>
              <div className="modal-body">
                <div className="alert alert-info">
                  <i className="fas fa-info-circle me-2"></i>
                  {completionModal.message ||
                    'Sevk tamamlanmadan önce teslimat durumunu ve varsa özel notları ekleyebilirsiniz.'}
                </div>
                {completionModal.transfer?.transferType === 'CUSTOMER_DELIVERY' && (
                  <div className="mb-3">
                    <div className="fw-bold">
                      <i className="fas fa-user-tag me-2 text-info"></i>
                      {completionModal.transfer.customerFullName}
                    </div>
                    <small className="text-muted d-block">
                      <i className="fas fa-phone me-1"></i>
                      {completionModal.transfer.customerPhone}
                    </small>
                    <small className="text-muted d-block">
                      <i className="fas fa-map-marker-alt me-1"></i>
                      {completionModal.transfer.customerAddress}
                    </small>
                  </div>
                )}
                <div className="mb-3">
                  <label htmlFor="completionNote" className="form-label">
                    <i className="fas fa-comment-alt me-1"></i>
                    Tamamlama Notu <span className="text-muted">(Opsiyonel)</span>
                  </label>
                  <textarea
                    id="completionNote"
                    className="form-control"
                    rows="4"
                    value={completionModal.note}
                    onChange={(e) => setCompletionModal({ ...completionModal, note: e.target.value })}
                    placeholder="Teslim alan kişi, adres detayları veya önemli gözlemler..."
                    maxLength="500"
                  />
                  <small className="text-muted">{completionModal.note.length}/500 karakter</small>
                </div>
              </div>
              <div className="modal-footer">
                <button
                  type="button"
                  className="btn btn-secondary"
                  onClick={() =>
                    setCompletionModal({
                      show: false,
                      transferId: null,
                      note: '',
                      message: '',
                      transfer: null,
                    })
                  }
                >
                  <i className="fas fa-times me-2"></i>
                  Vazgeç
                </button>
                <button
                  type="button"
                  className="btn btn-success"
                  onClick={() => {
                    handleTransferStatusChange(
                      completionModal.transferId,
                      'complete',
                      completionModal.note.trim()
                        ? { completionNote: completionModal.note.trim() }
                        : undefined
                    );
                    setCompletionModal({
                      show: false,
                      transferId: null,
                      note: '',
                      message: '',
                      transfer: null,
                    });
                  }}
                >
                  <i className="fas fa-check me-2"></i>
                  Kaydet ve Tamamla
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Audit Timeline Modal */}
      {auditModal.show && (
        <AuditTimelineModal
          entityType={auditModal.entityType}
          entityId={auditModal.entityId}
          onClose={() => setAuditModal({ show: false, entityType: null, entityId: null })}
        />
      )}

      {/* Stock Request Approval Modal */}
      {showApprovalModal && (
        <StockRequestApprovalModal
          onClose={() => setShowApprovalModal(false)}
          onApprove={async () => {
            try {
              await Promise.all([fetchAllData(), fetchStocks(stockPage)]);
              showSuccessToast('Stok listesi güncellendi.');
            } catch (err) {
              console.warn('Stock refresh after approval failed', err);
              showToast('Stoklar yenilenirken hata oluştu. Sayfayı yenileyin.', 'warning', 6000);
            }
          }}
          initialTab={approvalModalTab}
        />
      )}
      {showMyRequestsModal && <MyStockRequestsModal onClose={() => setShowMyRequestsModal(false)} />}
      {SecurityCodePrompt}
    </div>
  );
};

export default Stock;
