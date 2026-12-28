import { useState } from 'react';

/** randomUUID yalnızca https ve localhost'ta vardır; kimliğin gizli değil, tekil olması yeter. */
const newRequestId = () =>
  window.crypto?.randomUUID?.() ??
  'xxxxxxxx-xxxx-4xxx-8xxx-xxxxxxxxxxxx'.replace(/x/g, () => Math.floor(Math.random() * 16).toString(16));

/**
 * Pencerenin requestId'si: açılırken bir kez üretilir, alanlar değişse de her gönderimde aynıdır.
 * Yanıtı kaybolan istek yeniden gönderilince ikinci kayıt oluşmasın diye. Pencere kapanınca
 * bileşen sökülmelidir; yeniden açılan pencere yeni kimlik alır.
 */
export const useRequestId = () => useState(newRequestId)[0];
