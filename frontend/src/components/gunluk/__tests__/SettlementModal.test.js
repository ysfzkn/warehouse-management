import React from 'react';
import { act, fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import SettlementModal from '../SettlementModal';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-28';
const BANK = { id: 5, name: 'Ziraat Bankası', active: true };
const sale = (id, amount, date = '2026-12-26') => ({ id, type: 'SALE', method: 'CARD', amount, date });
// 0,1 + 0,2 gibi kayan nokta artığı bırakan tutarlar: toplam tam 38.650,50 olmalı.
const SALES = [sale(1, 18400.1), sale(2, 20250.2, '2026-12-27'), sale(3, 0.2)];
const payout = (extra, sales = SALES) => ({
  entry: {
    id: 90,
    type: 'BANK_SETTLEMENT',
    date: TODAY,
    amount: 38000,
    commission: 650.5,
    refundDeducted: 0,
    cancelledAt: null,
    ...extra,
  },
  gross: 38650.5,
  sales,
  cancellable: true,
});
const waiting = (entries) => [{ bankId: 5, bankName: BANK.name, total: 0, entries }];
const refused = (errorCode, message = 'Sunucunun sebebi', status = 409) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });
const LOST = new Error('Network Error');

const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();
const Ready = ({ children }) => useLedgerSetup().setup && children;
const show = async (props) => {
  render(
    <AdminToastProvider>
      <LedgerSetupProvider>
        <Ready>
          <SettlementModal
            bank={BANK}
            sales={SALES}
            date={TODAY}
            onSaved={onSaved}
            onClose={onClose}
            onReload={onReload}
            {...props}
          />
        </Ready>
      </LedgerSetupProvider>
    </AdminToastProvider>
  );
  await screen.findByRole('dialog');
};
const dialog = () => screen.getByRole('dialog');
const NET = 'Hesaba geçen tutar (₺)';
const REFUND = 'Düşülen iade (₺, isteğe bağlı)';
const DATE = 'Yattığı gün';
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => fireEvent.change(field(label), { target: { value } });
const press = (name) => act(async () => void fireEvent.click(screen.getByRole('button', { name })));
const result = () => screen.getByRole('status');
const sent = (call = 0) => ledgerApi.settle.mock.calls[call][0];

beforeEach(() => {
  localStorage.setItem('auth_user', 'ayse');
  onReload.mockResolvedValue(undefined);
  jest.spyOn(ledgerApi, 'me').mockResolvedValue({ admin: true, hasAccess: true, levels: {}, today: TODAY });
  jest.spyOn(ledgerApi, 'setup').mockResolvedValue({ branches: [], banks: [BANK], categories: [] });
  jest.spyOn(ledgerApi, 'settle').mockResolvedValue(payout());
  jest.spyOn(ledgerApi, 'pending').mockResolvedValue(waiting(SALES));
});

describe('kesinti önizlemesi', () => {
  test('brüt 38.650,50, yatan 38.000 → kesinti ₺650,50 (%1,68)', async () => {
    await show();
    expect(screen.getByRole('dialog', { name: 'Ziraat Bankası ödemesi' })).toHaveTextContent(
      '3 satış, toplam ₺38.650,50'
    );
    expect(result()).toHaveTextContent('Banka hareketinde görünen tutarı yazın.');
    write(NET, '38.000');
    expect(result()).toHaveTextContent('Banka kesintisi ₺650,50 (%1,68), gidere yazılır.');
  });

  test('yatan brütten fazlaysa kaydedilmez, eksik satış uyarısı görünür', async () => {
    await show();
    write(NET, '39.000');
    expect(dialog()).toHaveTextContent(
      'Yatan tutar seçilen kayıtlardan fazla. Eksik kayıt seçmiş olabilirsiniz.'
    );
    expect(result()).toHaveTextContent('Seçilen toplamdan ₺349,50 fazla.');
    expect(dialog()).not.toHaveTextContent('Banka kesintisi');
    await press('Kaydet');
    expect(ledgerApi.settle).not.toHaveBeenCalled();
    expect(field(NET)).toBeInvalid();
    expect(field(NET)).toHaveFocus();
  });

  test('düşülen iade kesintiden ayrılır ve "Müşteri iadesi" hatırlatması görünür', async () => {
    await show();
    write(NET, '37.000');
    expect(dialog()).not.toHaveTextContent('Müşteri iadesi');
    write(REFUND, '1.000');
    expect(result()).toHaveTextContent('Banka kesintisi ₺650,50 (%1,68), gidere yazılır.');
    expect(result()).toHaveTextContent(
      'İade burada gidere yazılmaz; henüz girmediyseniz “Müşteri iadesi” gideri olarak ekleyin.'
    );
    await press('Kaydet');
    expect(sent()).toMatchObject({ netAmount: 37000, refundDeducted: 1000 });
  });

  test('yatan ile iadenin toplamı satışları aşarsa kaydedilmez', async () => {
    await show();
    write(NET, '38.000');
    write(REFUND, '1.000');
    expect(dialog()).toHaveTextContent('Yatan tutar ile iadenin toplamı seçilen kayıtlardan fazla.');
    await press('Kaydet');
    expect(ledgerApi.settle).not.toHaveBeenCalled();
  });

  test('iade okunamıyorken not, zaten yazılmış tutarı yeniden istemez', async () => {
    await show();
    write(NET, '37.000');
    write(REFUND, '250,');
    expect(result()).toHaveTextContent('Düşülen iadeyi tamamlayın, banka kesintisi burada görünür.');
    expect(result()).not.toHaveTextContent('Banka hareketinde görünen tutarı yazın.');
  });

  test('tamamı yatınca kesinti yoktur; bütün para iadeye gittiyse yatan sıfır olabilir', async () => {
    await show();
    write(NET, '38650,50');
    expect(result()).toHaveTextContent('Banka kesintisi yok.');
    write(NET, '0');
    write(REFUND, '38650,50');
    await press('Kaydet');
    expect(sent()).toMatchObject({ netAmount: 0, refundDeducted: 38650.5 });
  });

  test.each([
    [NET, '', 'Hesaba geçen tutarı yazın, örneğin 1.250,50. Para geçmediyse 0 yazın.'],
    [NET, '1.25,50', 'Hesaba geçen tutarı yazın, örneğin 1.250,50. Para geçmediyse 0 yazın.'],
    [REFUND, 'yok', 'İadeyi sayı olarak yazın, örneğin 250,00. İade yoksa boş bırakın.'],
    [DATE, '', 'Bugünü ya da geçmiş bir günü seçin.'],
    [DATE, '2026-12-29', 'Bugünü ya da geçmiş bir günü seçin.'],
    [DATE, '2026-12-26', 'Seçtiğiniz en yeni kayıt 27.12.2026 tarihli. O günü ya da sonrasını seçin.'],
  ])('%s alanı "%s" iken gönderilmez, sebebi yazar', async (label, value, reason) => {
    await show();
    write(NET, '38.000');
    // Zaten boş olan alana boş yazmak olay üretmez.
    write(label, 'x');
    write(label, value);
    await press('Kaydet');
    expect(dialog()).toHaveTextContent(reason);
    expect(ledgerApi.settle).not.toHaveBeenCalled();
  });
});

describe('beklenen kesinti girilmişse', () => {
  const cut = (id, amount, expectedCommission) => ({ ...sale(id, amount), expectedCommission });

  // Kart 10.000, kesinti 200 → pencere 9.800 önerir.
  test('hesaba geçen, seçilenlerin netiyle dolu gelir ve tahmin olduğu yazar', async () => {
    await show({ sales: [cut(1, 10000, 200)] });
    expect(field(NET)).toHaveValue('9.800,00');
    expect(field(NET)).toHaveAccessibleDescription(
      'Tahmini tutar, girilmiş kesintilerle hesaplandı. Banka hareketinde görünen tutarla karşılaştırın, ' +
        'farklıysa düzeltin.'
    );
    expect(result()).toHaveTextContent('Banka kesintisi ₺200,00 (%2), gidere yazılır.');
    await press('Kaydet');
    expect(sent()).toMatchObject({ netAmount: 9800, expectedGross: 10000 });
  });

  test('gerçek tutar yazılınca tahmin notu kalkar ve yazılan gider', async () => {
    await show({ sales: [cut(1, 10000, 200)] });
    write(NET, '9.750');
    expect(dialog()).not.toHaveTextContent('Tahmini tutar');
    await press('Kaydet');
    expect(sent().netAmount).toBe(9750);
  });

  test('silinen tahmin kendiliğinden geri gelmez', async () => {
    await show({ sales: [cut(1, 10000, 200)] });
    write(NET, '');
    expect(field(NET)).toHaveValue('');
    await press('Kaydet');
    expect(ledgerApi.settle).not.toHaveBeenCalled();
  });

  test('kesintisi girilmemiş kayıt tam sayılır ve bu söylenir; hiçbirinde yoksa alan boştur', async () => {
    await show({ sales: [cut(1, 10000, 200), cut(2, 500, null)] });
    expect(field(NET)).toHaveValue('10.300,00');
    expect(dialog()).toHaveTextContent('1 kaydın kesintisi girilmediği için tutarı tam sayıldı.');
  });

  test('kesinti hiç girilmemişse tahmin uydurulmaz', async () => {
    await show({ sales: [cut(1, 10000, null)] });
    expect(field(NET)).toHaveValue('');
    expect(dialog()).not.toHaveTextContent('Tahmini tutar');
  });

  test('düşülen iade yazılınca tahmin de o kadar azalır', async () => {
    await show({ sales: [cut(1, 10000, 200)] });
    write(REFUND, '1.000');
    expect(field(NET)).toHaveValue('8.800,00');
    expect(result()).toHaveTextContent('Banka kesintisi ₺200,00 (%2)');
  });

  test('satışlar değişince dokunulmamış tahmin yeni seçime uyar', async () => {
    const SOLD = [cut(1, 10000, 200), cut(2, 5000, 100)];
    ledgerApi.settle.mockRejectedValueOnce(refused('LEDGER_003'));
    ledgerApi.pending.mockResolvedValue(waiting([SOLD[1]]));
    await show({ sales: SOLD });
    await press('Kaydet');
    expect(field(NET)).toHaveValue('4.900,00');
  });

  test('taksit tahsilatı satış diye sayılmaz', async () => {
    await show({ sales: [SALES[0], { ...sale(9, 300), type: 'INSTALMENT_COLLECTION' }] });
    expect(dialog()).toHaveTextContent('1 satış ve 1 taksit tahsilatı, toplam ₺18.700,10');
  });
});

describe('gönderim', () => {
  test('görülen toplam, boş iade için 0 ve seçilen satışlar gider; başarı söylenir', async () => {
    await show();
    write(NET, '38.000');
    await press('Kaydet');
    expect(sent()).toEqual({
      requestId: expect.stringMatching(/^[0-9a-f-]{36}$/),
      bankId: 5,
      date: TODAY,
      netAmount: 38000,
      refundDeducted: 0,
      expectedGross: 38650.5,
      entryIds: [1, 2, 3],
    });
    expect(screen.getByText('Ödeme işlendi, kayıtlar “Yattı” oldu.')).toBeInTheDocument();
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  // Listede varsayılan dönemin dışında kalabilir; kişi "olmadı" sanıp yeniden işlemesin.
  test('geçmiş güne işlenen ödeme, yazıldığı günü söyler', async () => {
    ledgerApi.settle.mockResolvedValue(payout({ date: '2026-12-27' }));
    await show();
    write(NET, '38.000');
    write(DATE, '2026-12-27');
    await press('Kaydet');
    expect(sent().date).toBe('2026-12-27');
    expect(
      screen.getByText('Ödeme işlendi, kayıtlar “Yattı” oldu. 27 Aralık Pazar gününe yazıldı.')
    ).toBeInTheDocument();
  });
});

describe('satışlar bu arada değiştiyse', () => {
  const fill = async () => {
    await show();
    write(NET, '18.000');
    write(REFUND, '100');
    write(DATE, '2026-12-27');
  };
  const expectTyped = () => {
    expect(field(NET)).toHaveValue('18.000');
    expect(field(REFUND)).toHaveValue('100');
    expect(field(DATE)).toHaveValue('2026-12-27');
  };

  test('LEDGER_004: yeni toplam gösterilir, yazılanlar kalır, kendiliğinden gönderilmez', async () => {
    ledgerApi.settle.mockRejectedValueOnce(refused('LEDGER_004'));
    ledgerApi.pending.mockResolvedValue(waiting([sale(1, 19400.1), SALES[1], SALES[2], sale(4, 500)]));
    await fill();
    await press('Kaydet');
    expect(dialog()).toHaveTextContent('3 satış, toplam ₺39.650,50');
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Seçtiğiniz kayıtlar siz bakarken değişti. Yeni toplam ₺39.650,50. Kontrol edip yeniden kaydedin.'
    );
    expectTyped();
    expect(ledgerApi.settle).toHaveBeenCalledTimes(1);
    expect(onReload).toHaveBeenCalledTimes(1);

    await press('Kaydet');
    expect(sent(1)).toMatchObject({ expectedGross: 39650.5, entryIds: [1, 2, 3] });
    expect(sent(1).requestId).toBe(sent(0).requestId);
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  // LEDGER_003: başkası işlemiş. VALIDATION_002: satış bu arada iptal edilmiş.
  test.each([['LEDGER_003'], ['VALIDATION_002']])('%s: artık beklemeyen satış düşer', async (code) => {
    ledgerApi.settle.mockRejectedValueOnce(refused(code));
    ledgerApi.pending.mockResolvedValue(waiting([SALES[1], SALES[2]]));
    await fill();
    await press('Kaydet');
    expect(dialog()).toHaveTextContent('2 satış, toplam ₺20.250,40');
    expect(screen.getByRole('alert')).toHaveTextContent('1 kayıt artık beklemiyor.');
    expectTyped();
    await press('Kaydet');
    expect(sent(1)).toMatchObject({ expectedGross: 20250.4, entryIds: [2, 3] });
  });

  test('yeni liste gelene kadar yeniden basılamaz', async () => {
    ledgerApi.settle.mockRejectedValueOnce(refused('LEDGER_003'));
    let answer;
    ledgerApi.pending.mockReturnValue(
      new Promise((resolve) => {
        answer = resolve;
      })
    );
    await fill();
    await press('Kaydet');
    expect(screen.getByRole('button', { name: 'Kaydediliyor…' })).toBeDisabled();
    await act(async () => answer(waiting([SALES[1]])));
    expect(screen.getByRole('button', { name: 'Kaydet' })).toBeEnabled();
  });

  test('hiçbiri beklemiyorsa pencere kapanır ve söyler', async () => {
    ledgerApi.settle.mockRejectedValueOnce(refused('LEDGER_003'));
    ledgerApi.pending.mockResolvedValue([]);
    await fill();
    await press('Kaydet');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(onSaved).not.toHaveBeenCalled();
    expect(
      screen.getByText('Seçtiğiniz kayıtlar artık bu bankada beklemiyor. Ödeme işlenmedi.')
    ).toBeInTheDocument();
  });

  test('liste değişmediyse ya da okunamadıysa sunucunun sebebi kalır', async () => {
    ledgerApi.settle.mockRejectedValue(refused('AUTH_001', 'Yetkiniz yok.', 403));
    await fill();
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent('Yetkiniz yok.');
    ledgerApi.pending.mockRejectedValue(LOST);
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent('Yetkiniz yok.');
    expect(dialog()).toHaveTextContent('3 satış, toplam ₺38.650,50');
    expectTyped();
  });
});

describe('yanıtı kaybolan gönderim', () => {
  const loseFirst = async () => {
    ledgerApi.settle.mockRejectedValueOnce(LOST);
    await show();
    write(NET, '38.000');
    await press('Kaydet');
  };

  test('aynı requestId ile yeniden gönderilir, aynı ödeme dönünce başarıdır', async () => {
    await loseFirst();
    expect(screen.getByRole('alert')).toHaveTextContent('ikinci ödeme oluşmaz');
    ledgerApi.settle.mockResolvedValue(payout({}, [...SALES].reverse()));
    await press('Kaydet');
    expect(sent(1)).toEqual(sent(0));
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test.each([
    ['tutar', payout({ amount: 38000 }), () => write(NET, '37.000')],
    ['iade', payout({ refundDeducted: 0 }), () => write(REFUND, '10')],
    ['gün', payout({ date: TODAY }), () => write(DATE, '2026-12-27')],
    ['satışlar', payout({}, SALES.slice(1)), () => {}],
  ])('ilk deneme başka bir %s ile kaydedilmişse başarı sayılmaz', async (_, first, edit) => {
    await loseFirst();
    edit();
    ledgerApi.settle.mockResolvedValue(first);
    await press('Kaydet');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.queryByText(/Ödeme işlendi/)).not.toBeInTheDocument();
    expect(dialog()).toHaveTextContent('İlk denemeniz kaydedilmiş');
    expect(dialog()).toHaveTextContent('hesaba geçen ₺38.000,00');
    expect(screen.queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
    await press('Kapat');
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('ilk ödeme bu arada geri alınmışsa yönetici bunu okur', async () => {
    await loseFirst();
    ledgerApi.settle.mockResolvedValue(payout({ cancelledAt: `${TODAY}T11:00:00` }, []));
    await press('Kaydet');
    expect(dialog()).toHaveTextContent('kaydedilmiş, sonra geri alınmış');
    expect(onSaved).not.toHaveBeenCalled();
  });

  // Geri alınan ödemeyi yönetici dışındakiler göremez, aynı requestId hep 404 döner.
  test('ilk ödeme geri alınmışsa yönetici olmayana yeniden seçmesi söylenir', async () => {
    await loseFirst();
    ledgerApi.settle.mockRejectedValue(refused('RESOURCE_001', 'Kayıt bulunamadı', 404));
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent(
      'İlk denemeniz kaydedilip geri alınmış olabilir. Pencereyi kapatıp kayıtları yeniden seçin.'
    );
  });

  // İlk ödeme kaydedildi, sonra kişinin bir mağazadaki yetkisi kalktı: aynı requestId 404 döner ve
  // satışlar yattığı için bekleyen listesinde de yoktur. "Ödeme işlenmedi" yanlış olurdu.
  test('satışların hiçbiri beklemiyorsa işlenmedi demez, işlenmiş olabileceğini söyler', async () => {
    await loseFirst();
    ledgerApi.settle.mockRejectedValue(refused('RESOURCE_001', 'Kayıt bulunamadı', 404));
    ledgerApi.pending.mockResolvedValue([]);
    await press('Kaydet');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(screen.queryByText(/Ödeme işlenmedi/)).not.toBeInTheDocument();
    expect(
      screen.getByText('Ödeme işlenmiş olabilir. Yeniden işlemeden önce bankanın yatan ödemelerine bakın.')
    ).toBeInTheDocument();
  });

  test('kapatılırken uyarır ve sayfayı yeniler', async () => {
    await loseFirst();
    await press('Vazgeç');
    expect(
      screen.getByText('Ödeme işlenmiş olabilir. Yeniden işlemeden önce bankanın yatan ödemelerine bakın.')
    ).toBeInTheDocument();
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(onReload).toHaveBeenCalledTimes(1);
  });
});
