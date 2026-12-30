import React from 'react';
import BankMoveModal from './BankMoveModal';
import EntryModal from './EntryModal';
import MoneyKindWindow from './MoneyKindWindow';

const KINDS = [
  { type: 'EXPENSE', name: 'Gider', detail: 'Kira, maaş, fatura gibi bir harcama', Modal: EntryModal },
  {
    type: 'BANK_OUT',
    name: 'Diğer',
    detail: 'Gider sayılmayan ödeme, örneğin kredi kartı borcu',
    Modal: BankMoveModal,
  },
];

/** "Ödeme yap": bank, sayfada seçili banka; pasifse yeni kayıtta banka seçili gelmez. */
export default function BankOutWindow({ bank, ...props }) {
  return (
    <MoneyKindWindow
      title="Ödeme yap"
      question={`${bank.name} hesabından yapılan ödeme ne için?`}
      kinds={KINDS}
      props={{ ...props, preset: { method: 'TRANSFER', bankId: bank.active ? bank.id : null } }}
    />
  );
}
