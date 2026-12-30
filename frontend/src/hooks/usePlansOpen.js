import { useState } from 'react';

/**
 * Taksit planının düzenleme bölümü açık mı: [open, setOpen]. Kaydetme denemesi planda sorun bulursa
 * bir kez açılır; sorun yazarken çözülünce kapanmaz, yalnızca kişi kapatır. Tutar silinirken plan
 * ekrandan kalkabildiği için plan bölümünde değil, onu çizen pencerede çağrılmalı.
 */
export function usePlansOpen({ attempts, problems }) {
  const [open, setOpen] = useState(false);
  const [seen, setSeen] = useState(attempts);
  if (seen !== attempts) {
    setSeen(attempts);
    if (problems.plan) setOpen(true);
  }
  return [open, setOpen];
}
