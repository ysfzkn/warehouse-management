import React from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { activeFirst, itemName } from '../../utils/ledgerItems';

/** Sayfanın mağaza seçimi; kişi tek mağaza görüyorsa çıkmaz. value ve onChange: id, hepsi için null. */
export default function StoreSelect({ value, onChange, disabled = false }) {
  const { setup } = useLedgerSetup();
  if (setup.branches.length < 2) return null;
  return (
    <select
      className="form-select"
      aria-label="Mağaza"
      disabled={disabled}
      value={value ?? ''}
      onChange={(event) => onChange(Number(event.target.value) || null)}
    >
      <option value="">Tüm mağazalar</option>
      {activeFirst(setup.branches).map((branch) => (
        <option key={branch.id} value={branch.id}>
          {itemName(branch)}
        </option>
      ))}
    </select>
  );
}
