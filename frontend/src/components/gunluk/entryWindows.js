import CashMoveModal from './CashMoveModal';
import CountDetails from './CountDetails';
import EntryModal from './EntryModal';
import ReceivableModal from './ReceivableModal';
import SettlementDetail from './SettlementDetail';

const WINDOWS = {
  SALE: EntryModal,
  EXPENSE: EntryModal,
  BANK_DEPOSIT: CashMoveModal,
  CASH_IN: CashMoveModal,
  CASH_OUT: CashMoveModal,
  REGISTER_TRANSFER: CashMoveModal,
  OPENING_RECEIVABLE: ReceivableModal,
  BANK_SETTLEMENT: SettlementDetail,
  COUNT_SURPLUS: CountDetails,
  COUNT_SHORTAGE: CountDetails,
};

/** Kayıtlı hareketin, türüne uyan penceresi. */
export const windowFor = (type) => WINDOWS[type];
