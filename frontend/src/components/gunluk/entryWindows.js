import BankMoveModal from './BankMoveModal';
import CashMoveModal from './CashMoveModal';
import CollectionModal from './CollectionModal';
import CountDetails from './CountDetails';
import EntryModal from './EntryModal';
import OpeningInstalmentModal from './OpeningInstalmentModal';
import ReceivableModal from './ReceivableModal';
import SettlementDetail from './SettlementDetail';

const WINDOWS = {
  SALE: EntryModal,
  EXPENSE: EntryModal,
  INSTALMENT_COLLECTION: CollectionModal,
  OPENING_INSTALMENT: OpeningInstalmentModal,
  BANK_DEPOSIT: CashMoveModal,
  BANK_TRANSFER: BankMoveModal,
  BANK_IN: BankMoveModal,
  BANK_OUT: BankMoveModal,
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
