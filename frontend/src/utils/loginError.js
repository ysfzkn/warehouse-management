export const UNAVAILABLE =
  'Uygulamaya şu anda geçici olarak erişilemiyor. Lütfen biraz sonra yeniden deneyin.';

/**
 * Giriş isteği başarısız olunca gösterilecek metin. Sunucuya ulaşılamadıysa (yeni sürüm çıkarken 502/503,
 * bağlantı yok) bilgiler denetlenmemiştir; yanlış oldukları söylenmez. wrongCredentials: 401 metni.
 */
export const loginErrorMessage = (err, wrongCredentials) => {
  const status = err?.response?.status;
  if (!status || status >= 500) return UNAVAILABLE;
  const message = err.response.data?.message;
  if (message) return message; // "Çok fazla yanlış deneme. 15 dakika sonra tekrar deneyin." gibi.
  return status === 401 ? wrongCredentials : 'Giriş yapılamadı. Lütfen yeniden deneyin.';
};

/** Yayın sırasında vekil sunucu 200 ile HTML sayfa döndürebilir; belirteci olmayan yanıt giriş sayılmaz. */
export const requireToken = (data) => {
  if (!data?.token) throw new Error('Giriş yanıtında belirteç yok');
  return data;
};
