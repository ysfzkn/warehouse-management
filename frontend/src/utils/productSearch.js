import axios from 'axios';

const PAGE_SIZE = 100;

/**
 * Adı ya da stok kodu eşleşen, bu depoda stok satırı olmayan ürünler. Setler gelmez: setin kendi
 * stoğu yoktur, makbuza üyeleri yazılır.
 *
 * @returns `truncated`: eşleşen ürün tek sayfaya sığmadı, aranan ürün listede olmayabilir
 */
export const findProductsWithoutRow = async (query, stocks) => {
  const res = await axios.get('/api/products', {
    params: {
      search: query,
      page: 0,
      size: PAGE_SIZE,
      productType: 'SIMPLE',
      sortBy: 'name',
      sortDir: 'asc',
    },
  });
  const recorded = new Set(stocks.map((stock) => stock.product?.id));
  const found = Array.isArray(res.data?.content) ? res.data.content : [];
  return {
    products: found.filter((product) => !recorded.has(product.id)),
    truncated: res.data?.totalPages > 1,
  };
};
