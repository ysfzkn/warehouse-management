const AUTH_KEYS = ['auth_token', 'auth_role', 'auth_user'];

/**
 * Oturum değişince listener'ı çağırır ve aboneliği bitiren işlevi döndürür. Bu sekmedeki değişikliği
 * 'auth-changed', başka sekmedekini 'storage' bildirir. Storage olayı her kayıtta gelir (örneğin
 * sohbet geçmişi); yalnızca oturum anahtarlarına ve localStorage.clear() anlamındaki null'a bakılır.
 */
export const onAuthChange = (listener) => {
  const onStorage = ({ key }) => {
    if (key === null || AUTH_KEYS.includes(key)) listener();
  };
  window.addEventListener('storage', onStorage);
  window.addEventListener('auth-changed', listener);
  return () => {
    window.removeEventListener('storage', onStorage);
    window.removeEventListener('auth-changed', listener);
  };
};
