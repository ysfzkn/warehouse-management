import { windowFor } from '../entryWindows';
import CashMoveModal from '../CashMoveModal';
import CountDetails from '../CountDetails';
import EntryModal from '../EntryModal';
import ReceivableModal from '../ReceivableModal';
import SettlementDetail from '../SettlementDetail';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

// Yanlış pencere açılırsa sunucu kaydı "bu türde kullanılmaz" diye reddeder, kayıt düzeltilemez.
test.each([
  ['SALE', EntryModal],
  ['EXPENSE', EntryModal],
  ['BANK_DEPOSIT', CashMoveModal],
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
