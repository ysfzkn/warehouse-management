import React from 'react';
import BankMoveModal from './BankMoveModal';
import CollectionModal from './CollectionModal';
import EntryModal from './EntryModal';
import MoneyKindWindow from './MoneyKindWindow';

const KINDS = [
  { type: 'SALE', name: 'Satış', detail: 'Müşteri satışın parasını gönderdi', Modal: EntryModal },
  {
    type: 'INSTALMENT_COLLECTION',
    name: 'Tahsilat',
    detail: 'Müşterinin borcuna ya da taksidine ödediği para, satışa eklenmez',
    Modal: CollectionModal,
  },
  { type: 'BANK_IN', name: 'Diğer', detail: 'Satış sayılmayan para', Modal: BankMoveModal },
];

/** "Havale geldi": bank, sayfada seçili banka; pasifse yeni kayıtta banka seçili gelmez. */
export default function BankInWindow({ bank, ...props }) {
  return (
    <MoneyKindWindow
      title="Havale geldi"
      question={`${bank.name} hesabına gelen para ne için?`}
      kinds={KINDS}
      props={{ ...props, preset: { method: 'TRANSFER', bankId: bank.active ? bank.id : null } }}
    />
  );
}
