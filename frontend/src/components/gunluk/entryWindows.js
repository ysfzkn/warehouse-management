import CashMoveModal from './CashMoveModal';
import CountDetails from './CountDetails';
import EntryModal from './EntryModal';
import ReceivableModal from './ReceivableModal';

const WINDOWS = {
  SALE: EntryModal,
  EXPENSE: EntryModal,
  BANK_DEPOSIT: CashMoveModal,
  CASH_IN: CashMoveModal,
  CASH_OUT: CashMoveModal,
  REGISTER_TRANSFER: CashMoveModal,
  OPENING_RECEIVABLE: ReceivableModal,
  COUNT_SURPLUS: CountDetails,
  COUNT_SHORTAGE: CountDetails,
};

/** Hareket türünün penceresi; penceresi olmayan türün (BANK_SETTLEMENT) satırı tıklanmaz. */
export const windowFor = (type) => WINDOWS[type];
