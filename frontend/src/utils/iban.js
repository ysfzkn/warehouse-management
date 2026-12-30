/** Türkiye IBAN'ı: TR ve 24 rakam. Saklanan ve gönderilen hâli boşluksuzdur. */
export const cleanIban = (text) =>
  String(text ?? '')
    .replace(/\s/g, '')
    .toUpperCase();

/** "TR330006100519786457841326" → "TR33 0006 1005 1978 6457 8413 26" */
export const formatIban = (iban) => cleanIban(iban).replace(/(.{4})(?=.)/g, '$1 ');

/** Kontrol basamakları (mod 97) tutuyor mu; tek hane yanlış yazılan IBAN burada yakalanır. */
export const isIban = (text) => {
  const iban = cleanIban(text);
  if (!/^TR\d{24}$/.test(iban)) return false;
  // T = 29, R = 27: ülke kodu ve kontrol basamakları sona alınır.
  const digits = `${iban.slice(4)}2927${iban.slice(2, 4)}`;
  return [...digits].reduce((rest, digit) => (rest * 10 + Number(digit)) % 97, 0) === 1;
};
