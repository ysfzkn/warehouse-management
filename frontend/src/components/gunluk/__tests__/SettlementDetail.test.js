import React from 'react';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import SettlementDetail from '../SettlementDetail';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-28';
const sale = (id, extra) => ({
  id,
  type: 'SALE',
  method: 'CARD',
  date: '2026-12-25',
  amount: 100,
  branchId: 1,
  branchName: 'Merkez',
  description: null,
  ...extra,
});
const ENTRY = {
  id: 90,
  type: 'BANK_SETTLEMENT',
  bankId: 5,
  bankName: 'Ziraat Bankası',
  date: TODAY,
  createdAt: `${TODAY}T09:05:00`,
  createdBy: 'yonetici',
  amount: 23608,
  commission: 492,
  refundDeducted: 500,
  cancelledAt: null,
  cancelledBy: null,
  cancelReason: null,
  version: 3,
};
const SETTLEMENT = {
  entry: ENTRY,
  gross: 24600,
  sales: [
    sale(1, { amount: 18400, description: 'Koltuk takımı' }),
    sale(2, { amount: 6200, branchId: 2, branchName: 'Çarşı' }),
  ],
  cancellable: true,
};
const UNDONE = {
  ...SETTLEMENT,
  entry: {
    ...ENTRY,
    cancelledAt: `${TODAY}T11:30:00`,
    cancelledBy: 'yonetici',
    cancelReason: 'Yanlış tutar',
    version: 4,
  },
  sales: [],
  cancellable: false,
};
const refused = (errorCode, message = 'Sunucunun sebebi', status = 409) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });
const GONE = refused('RESOURCE_001', 'Kayıt bulunamadı', 404);
const LOST = new Error('Network Error');

const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();
const Ready = ({ children }) => useLedgerSetup().setup && children;
const show = async () => {
  await act(
    async () =>
      void render(
        <AdminToastProvider>
          <LedgerSetupProvider>
            <Ready>
              <SettlementDetail entry={ENTRY} onSaved={onSaved} onClose={onClose} onReload={onReload} />
            </Ready>
          </LedgerSetupProvider>
        </AdminToastProvider>
      )
  );
};
const dialog = () => screen.getByRole('dialog');
const button = (name) => screen.queryByRole('button', { name });
const press = (name) => act(async () => void fireEvent.click(button(name)));
const REASON = 'Geri alma sebebi';
const giveReason = (value) => fireEvent.change(screen.getByLabelText(REASON), { target: { value } });
const UNDO = 'Ödemeyi geri al';
const undo = async () => {
  await press(UNDO);
  giveReason(' Yanlış tutar ');
  await press(UNDO);
};

beforeEach(() => {
  localStorage.setItem('auth_user', 'ayse');
  onReload.mockResolvedValue(undefined);
  jest.spyOn(ledgerApi, 'me').mockResolvedValue({ admin: false, hasAccess: true, levels: {}, today: TODAY });
  jest.spyOn(ledgerApi, 'setup').mockResolvedValue({ branches: [], banks: [], categories: [] });
  jest.spyOn(ledgerApi, 'settlement').mockResolvedValue(SETTLEMENT);
  jest.spyOn(ledgerApi, 'cancelSettlement').mockResolvedValue({ ...UNDONE, sales: SETTLEMENT.sales });
  jest.spyOn(ledgerApi, 'entryHistory').mockResolvedValue([]);
});

describe('ödemenin içi', () => {
  test('rakamlar, içindeki satışlar ve kimin işlediği görünür', async () => {
    await show();
    expect(ledgerApi.settlement).toHaveBeenCalledWith(90);
    expect(screen.getByRole('dialog', { name: 'Ziraat Bankası ödemesi' })).toBeInTheDocument();
    [
      'Yattığı gün: 28 Aralık Pazartesi',
      'Kart tutarı ₺24.600,00',
      'Banka kesintisi -₺492,00 (%2)',
      'Düşülen iade ₺500,00',
      'Hesaba geçen ₺23.608,00',
      'yonetici işledi, 28.12.2026 09:05',
    ].forEach((text) => expect(dialog()).toHaveTextContent(text));
    const rows = within(screen.getByRole('table')).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent('25 AraKoltuk takımı');
    expect(rows[0]).toHaveTextContent('₺18.400,00');
    expect(rows[1]).toHaveTextContent('Çarşı');
    expect(screen.queryByRole('checkbox')).not.toBeInTheDocument();
  });

  test('toplam, yalnızca satışlardan oluşuyorsa satış rengindedir', async () => {
    await show();
    expect(screen.getByText('₺24.600,00')).toHaveClass('gunluk-sale');
  });

  test('içinde taksit tahsilatı varsa toplam satış renginde yazılmaz', async () => {
    const [first, second] = SETTLEMENT.sales;
    ledgerApi.settlement.mockResolvedValue({
      ...SETTLEMENT,
      sales: [first, { ...second, type: 'INSTALMENT_COLLECTION' }],
    });
    await show();
    expect(screen.getByText('₺24.600,00')).not.toHaveClass('gunluk-sale');
  });

  test('iade yoksa satırı çıkmaz', async () => {
    ledgerApi.settlement.mockResolvedValue({
      ...SETTLEMENT,
      entry: { ...ENTRY, amount: 24108, refundDeducted: 0 },
    });
    await show();
    expect(dialog()).not.toHaveTextContent('Düşülen iade');
  });

  test('geri alma yetkisi sunucunun cancellable alanından gelir', async () => {
    ledgerApi.settlement.mockResolvedValue({ ...SETTLEMENT, cancellable: false });
    await show();
    expect(button(UNDO)).not.toBeInTheDocument();
    expect(button('Kapat')).toBeInTheDocument();
  });

  test('geri alınmış ödeme kimin neden geri aldığını söyler, yeniden geri alınamaz', async () => {
    ledgerApi.settlement.mockResolvedValue(UNDONE);
    await show();
    expect(dialog()).toHaveTextContent(
      'yonetici bu ödemeyi geri aldı, 28.12.2026 11:30. Sebep: Yanlış tutar'
    );
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
    expect(button(UNDO)).not.toBeInTheDocument();
    // Arkadaki listede hâlâ yatmış görünüyor.
    await press('Kapat');
    expect(onReload).toHaveBeenCalledTimes(1);
  });

  test('geçerli ödemeyi kapatmak sayfayı yenilemez', async () => {
    await show();
    await press('Kapat');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(onReload).not.toHaveBeenCalled();
  });

  test('yüklenemezse sebebi yazar, yeniden denenir', async () => {
    ledgerApi.settlement.mockRejectedValueOnce(LOST);
    await show();
    expect(dialog()).toHaveTextContent('Sunucuya ulaşılamadı');
    await press('Yeniden dene');
    expect(dialog()).toHaveTextContent('Koltuk takımı');
  });

  test('artık görünmüyorsa anlatır, kapanınca sayfa yenilenir', async () => {
    ledgerApi.settlement.mockRejectedValue(GONE);
    await show();
    expect(dialog()).toHaveTextContent('Bu ödeme geri alınmış ya da artık görme yetkiniz yok.');
    expect(button('Yeniden dene')).not.toBeInTheDocument();
    await press('Kapat');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(onReload).toHaveBeenCalledTimes(1);
  });
});

describe('ödemeyi geri alma', () => {
  test('ne olacağını yazar, sebep ister', async () => {
    await show();
    await press(UNDO);
    expect(screen.getByRole('dialog', { name: UNDO })).toHaveTextContent(
      '2 satış yeniden bankada bekliyor olacak. ₺492,00 banka kesintisi giderden çıkar.'
    );
    await press(UNDO);
    expect(ledgerApi.cancelSettlement).not.toHaveBeenCalled();
    expect(screen.getByLabelText(REASON)).toBeInvalid();
  });

  // Yönetici olmayan geri aldığı ödemeyi artık okuyamaz (404); pencere yeniden sormamalı.
  test('başarıda yeniden okumadan kapanır', async () => {
    await show();
    ledgerApi.settlement.mockRejectedValue(GONE);
    await undo();
    expect(ledgerApi.cancelSettlement).toHaveBeenCalledWith(90, { reason: 'Yanlış tutar', version: 3 });
    expect(ledgerApi.settlement).toHaveBeenCalledTimes(1);
    expect(screen.getByText('Ödeme geri alındı. 2 satış yeniden bankada bekliyor.')).toBeInTheDocument();
    expect(onSaved).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  test('Vazgeç ödemenin içine döner', async () => {
    await show();
    await press(UNDO);
    await press('Vazgeç');
    expect(dialog()).toHaveTextContent('Koltuk takımı');
    expect(onClose).not.toHaveBeenCalled();
  });

  test('bu arada değiştiyse yenisi yüklenir, onay yeniden istenir', async () => {
    await show();
    ledgerApi.cancelSettlement.mockRejectedValueOnce(refused('LEDGER_004'));
    ledgerApi.settlement.mockResolvedValue({ ...SETTLEMENT, entry: { ...ENTRY, version: 4 } });
    await undo();
    expect(screen.getByRole('alert')).toHaveTextContent('Hâlâ gerekiyorsa yeniden geri alın.');
    expect(ledgerApi.cancelSettlement).toHaveBeenCalledTimes(1);
    expect(onReload).toHaveBeenCalled();
    await press(UNDO);
    expect(ledgerApi.cancelSettlement).toHaveBeenLastCalledWith(90, { reason: 'Yanlış tutar', version: 4 });
  });

  test('başkası geri aldıysa yönetici kimin aldığını görür', async () => {
    await show();
    ledgerApi.cancelSettlement.mockRejectedValue(refused('VALIDATION_002', 'zaten geri alınmış', 400));
    ledgerApi.settlement.mockResolvedValue(UNDONE);
    await undo();
    expect(dialog()).toHaveTextContent('yonetici bu ödemeyi geri aldı');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  test('başkası geri aldıysa yönetici olmayanda pencere hatasız kapanır', async () => {
    await show();
    ledgerApi.cancelSettlement.mockRejectedValue(GONE);
    ledgerApi.settlement.mockRejectedValue(GONE);
    await undo();
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(onReload).toHaveBeenCalled();
    expect(screen.getByText('Bu ödeme geri alınmış ya da artık görme yetkiniz yok.')).toBeInTheDocument();
  });

  test('yanıt kaybolduktan sonra yeniden basınca geri alındığı anlaşılır', async () => {
    await show();
    ledgerApi.cancelSettlement.mockRejectedValueOnce(LOST).mockRejectedValue(GONE);
    await undo();
    expect(screen.getByRole('alert')).toHaveTextContent('Geri alınıp alınmadığı öğrenilemedi');
    ledgerApi.settlement.mockRejectedValue(GONE);
    await press(UNDO);
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(screen.getByText('Ödeme geri alındı.')).toBeInTheDocument();
  });

  test('yetki reddinde sunucunun sebebi görünür, geri alma adımı kapanır', async () => {
    await show();
    ledgerApi.cancelSettlement.mockRejectedValue(refused('AUTH_001', 'Yetkiniz yok.', 403));
    ledgerApi.settlement.mockResolvedValue({ ...SETTLEMENT, cancellable: false });
    await undo();
    expect(screen.getByRole('alert')).toHaveTextContent('Yetkiniz yok.');
    expect(button(UNDO)).not.toBeInTheDocument();
  });
});
