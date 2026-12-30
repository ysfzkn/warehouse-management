import { windowFor } from '../entryWindows';
import BankMoveModal from '../BankMoveModal';
import CashMoveModal from '../CashMoveModal';
import CollectionModal from '../CollectionModal';
import CountDetails from '../CountDetails';
import EntryModal from '../EntryModal';
import OpeningInstalmentModal from '../OpeningInstalmentModal';
import ReceivableModal from '../ReceivableModal';
import SettlementDetail from '../SettlementDetail';
import { TYPE_NAMES } from '../../../utils/ledgerEntryTexts';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

// Yanlış pencere açılırsa sunucu kaydı "bu türde kullanılmaz" diye reddeder, kayıt düzeltilemez.
test.each([
  ['SALE', EntryModal],
  ['EXPENSE', EntryModal],
  ['BANK_DEPOSIT', CashMoveModal],
  ['INSTALMENT_COLLECTION', CollectionModal],
  ['OPENING_INSTALMENT', OpeningInstalmentModal],
  ['BANK_TRANSFER', BankMoveModal],
  ['BANK_IN', BankMoveModal],
  ['BANK_OUT', BankMoveModal],
  ['CASH_IN', CashMoveModal],
  ['CASH_OUT', CashMoveModal],
  ['REGISTER_TRANSFER', CashMoveModal],
  ['OPENING_RECEIVABLE', ReceivableModal],
  ['COUNT_SURPLUS', CountDetails],
  ['COUNT_SHORTAGE', CountDetails],
  ['BANK_SETTLEMENT', SettlementDetail],
])('%s kaydının penceresi', (type, expected) => {
  expect(windowFor(type)).toBe(expected);
});

// Penceresi unutulan yeni tür, satırına basılınca sayfayı düşürür.
test('listede adı olan her türün penceresi vardır', () => {
  expect(Object.keys(TYPE_NAMES).filter((type) => !windowFor(type))).toEqual([]);
});
