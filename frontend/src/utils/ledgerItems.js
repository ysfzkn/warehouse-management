/** Mağaza, kasa, banka ve gider türü listelerinin ortak gösterimi: { id, name, active }. */

/** Sıra korunur, pasifler sona alınır. */
export const activeFirst = (items) => [
  ...items.filter((item) => item.active),
  ...items.filter((item) => !item.active),
];

export const itemName = ({ name, active }) => (active ? name : `${name} (pasif)`);
