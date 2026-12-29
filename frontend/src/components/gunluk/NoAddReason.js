import React from 'react';
import { Link } from 'react-router-dom';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { whyCannotAdd } from '../../utils/ledgerRegisters';

/** date gününe neden kayıt eklenemediği; kasayı kendisi ekleyebilecek kişiye yolu gösterir. */
export default function NoAddReason({ branchId, date }) {
  const { me, setup } = useLedgerSetup();
  const reason = whyCannotAdd({ me, setup, date, branchId });
  if (!reason) return null;
  const { text, canSetUp } = reason;
  return (
    <p className="gunluk-muted">
      {text}
      {canSetUp === false && ' Yöneticinizden eklemesini isteyin.'}
      {canSetUp && (
        <>
          {' '}
          <Link to="/gunluk/magazalar">Mağazalar ve yetkiler ekranından ekleyin</Link>.
        </>
      )}
    </p>
  );
}
