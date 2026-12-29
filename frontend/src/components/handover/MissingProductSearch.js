import React, { useState } from 'react';

const MIN_QUERY = 2;

/**
 * Depoda stok satırı olmayan ürünü arar. Mal eldeyse makbuzu kesilebilmeli; satır ancak makbuz
 * kaydedilince açılır.
 *
 * Arama metni ya da depo değişince çağıran `key` ile sıfırlar: eski sonuç yeni depoya ait değildir.
 */
export default function MissingProductSearch({ query, onSearch, selectedProductId, onSelect, disabled }) {
  const [state, setState] = useState({ status: 'idle' });

  const search = async () => {
    if (query.length < MIN_QUERY) {
      setState({ status: 'short' });
      return;
    }
    setState({ status: 'loading' });
    try {
      setState({ status: 'ready', ...(await onSearch(query)) });
    } catch (e) {
      setState({ status: 'error', message: e?.response?.data?.message || 'Ürünler aranamadı.' });
    }
  };

  if (state.status === 'error') {
    return (
      <div
        role="alert"
        className="alert alert-warning py-2 px-3 small d-flex align-items-center justify-content-between gap-2 mt-2 mb-0"
      >
        <span>{state.message}</span>
        <button
          type="button"
          className="btn btn-sm btn-outline-secondary flex-shrink-0"
          onClick={search}
          disabled={disabled}
        >
          Yeniden dene
        </button>
      </div>
    );
  }

  if (state.status === 'ready') {
    return (
      <div className="mt-2" role="group" aria-label="Bu depoda kaydı olmayan ürünler">
        <div className="small fw-semibold mb-1">Bu depoda kaydı olmayan ürünler</div>
        {state.products.length === 0 ? (
          <div className="small text-muted" role="status">
            Bu adla başka ürün bulunamadı.
          </div>
        ) : (
          <div className="list-group" style={{ maxHeight: 220, overflowY: 'auto' }}>
            {state.products.map((product) => (
              <label
                key={product.id}
                htmlFor={`missing-product-${product.id}`}
                className="list-group-item d-flex gap-2 py-2"
              >
                <input
                  id={`missing-product-${product.id}`}
                  type="radio"
                  name="stockPick"
                  className="form-check-input flex-shrink-0 mt-1"
                  aria-label={product.name}
                  checked={selectedProductId === product.id}
                  disabled={disabled}
                  onChange={() => onSelect(product)}
                />
                <span className="small" style={{ minWidth: 0 }}>
                  <span className="d-block fw-semibold text-break">{product.name}</span>
                  <span className="text-muted">{product.sku}</span>
                </span>
              </label>
            ))}
          </div>
        )}
        {state.truncated && (
          <div className="form-text">Çok sayıda ürün eşleşti. Aradığınız yoksa adı daha uzun yazın.</div>
        )}
      </div>
    );
  }

  const loading = state.status === 'loading';
  return (
    <div className="mt-1">
      <button
        type="button"
        className="btn btn-link btn-sm px-0 text-start"
        onClick={search}
        disabled={disabled || loading}
      >
        {loading && <span className="spinner-border spinner-border-sm me-1" aria-hidden="true"></span>}
        Bu depoda kaydı olmayan ürünlerde ara
      </button>
      {state.status === 'short' && (
        <div className="small text-danger" role="alert">
          Yukarıdaki kutuya ürün adından ya da stok kodundan en az {MIN_QUERY} harf yazın.
        </div>
      )}
    </div>
  );
}
