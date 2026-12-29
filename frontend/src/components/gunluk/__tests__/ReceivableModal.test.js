import React, { useState } from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import ReceivableModal from '../ReceivableModal';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const BANKS = [
  { id: 5, name: 'Ziraat Bankası', active: true },
  { id: 6, name: 'İş Bankası', active: true },
  { id: 7, name: 'Eski Banka', active: false },
];
const ENTRY = {
  id: 40,
  type: 'OPENING_RECEIVABLE',
  date: '2026-12-20',
  createdAt: '2026-12-20T10:15:30.123456',
  amount: 40000,
  bankId: 5,
  bankName: 'Ziraat Bankası',
  description: 'Kasım satışları',
  createdBy: 'yonetici',
  editable: true,
  lockReason: null,
  version: 3,
};
const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();

/** Tanımlar gelince açılır, sayfadaki gibi onClose ve onSaved ile kapanır. */
const Page = (props) => {
  const { setup } = useLedgerSetup();
  const [open, setOpen] = useState(true);
  const closing = (callback) => () => {
    callback();
    setOpen(false);
  };
  return (
    open &&
    setup && (
      <ReceivableModal
        bankId={5}
        onSaved={closing(onSaved)}
        onClose={closing(onClose)}
        onReload={onReload}
        {...props}
      />
    )
  );
};
const historyLoaded = () =>
  waitFor(() => expect(screen.queryByText('Geçmiş yükleniyor…')).not.toBeInTheDocument());
const show = async (props) => {
  render(
    <AdminToastProvider>
      <LedgerSetupProvider>
        <Page {...props} />
      </LedgerSetupProvider>
    </AdminToastProvider>
  );
  await screen.findByRole('dialog');
  await historyLoaded();
};
const field = (label) => screen.getByLabelText(label);
const write = (label, value) => fireEvent.change(field(label), { target: { value } });
const press = (name) => act(async () => void fireEvent.click(screen.getByRole('button', { name })));
const answered = (status, errorCode, message) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });
const lost = () => new Error('Network Error');
// Sunucunun gerçek metni.
const STALE = 'Bu kayıt siz açtıktan sonra değişti. Yenileyip tekrar deneyin.';
const stale = () => answered(409, 'LEDGER_004', STALE);

beforeEach(() => {
  onReload.mockResolvedValue({});
  jest
    .spyOn(ledgerApi, 'me')
    .mockResolvedValue({ admin: true, hasAccess: true, levels: {}, today: '2026-12-28' });
  jest.spyOn(ledgerApi, 'setup').mockResolvedValue({ branches: [], banks: BANKS, categories: [] });
  jest
    .spyOn(ledgerApi, 'createEntry')
    .mockImplementation(async (body) => ({ ...ENTRY, ...body, version: 0 }));
  jest.spyOn(ledgerApi, 'updateEntry').mockImplementation(async (id, body) => ({ ...ENTRY, ...body }));
  jest.spyOn(ledgerApi, 'cancelEntry').mockResolvedValue({ ...ENTRY, editable: false });
  jest.spyOn(ledgerApi, 'entryHistory').mockResolvedValue([]);
  jest.spyOn(ledgerApi, 'entries').mockResolvedValue({ content: [ENTRY] });
});

test('yeni alacak seçilen banka ve sunucunun bugünüyle kaydedilir', async () => {
  await show();
  expect(field('Tarih')).toHaveValue('2026-12-28');
  expect(field('Tarih')).toHaveAttribute('max', '2026-12-28');
  write('Tutar (₺)', '1250.50');
  write('Tarih', '2026-12-01');
  await press('Kaydet');
  expect(ledgerApi.createEntry).toHaveBeenCalledWith({
    requestId: expect.stringMatching(/^[\da-f]{8}-[\da-f]{4}-4[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/),
    type: 'OPENING_RECEIVABLE',
    amount: 1250.5,
    date: '2026-12-01',
    bankId: 5,
    description: null,
  });
  expect(onSaved).toHaveBeenCalledTimes(1);
});

test('okunamayan ya da sıfır tutar gönderilmez', async () => {
  await show();
  for (const text of ['', '0', '1.25,50']) {
    write('Tutar (₺)', text);
    await press('Kaydet');
    expect(field('Tutar (₺)')).toBeInvalid();
  }
  expect(ledgerApi.createEntry).not.toHaveBeenCalled();
});

test('yeni alacakta pasif banka seçilemez, eski kaydın pasif bankası yerinde durur', async () => {
  await show({ entry: { ...ENTRY, bankId: 7, bankName: 'Eski Banka' } });
  const names = () => [...field('Banka').options].map((o) => o.textContent);
  expect(names()).toEqual(['Ziraat Bankası', 'İş Bankası', 'Eski Banka (pasif)']);
  expect(field('Banka')).toHaveValue('7');
});

test('yeni alacağın banka listesinde pasif banka yoktur', async () => {
  await show();
  expect([...field('Banka').options].map((o) => o.textContent)).toEqual(['Ziraat Bankası', 'İş Bankası']);
});

// Aksi hâlde listede başka banka görünür, istek ise pasif olanla gider.
test('seçili banka pencere açıkken pasife alınırsa işaretlenerek listede kalır', async () => {
  await show();
  ledgerApi.setup.mockResolvedValue({
    branches: [],
    banks: BANKS.map((bank) => (bank.id === 5 ? { ...bank, active: false } : bank)),
    categories: [],
  });
  await act(async () => void window.dispatchEvent(new Event('focus')));
  expect(field('Banka')).toHaveDisplayValue('Ziraat Bankası (pasif)');
  write('Banka', '6');
  expect([...field('Banka').options].map((o) => o.textContent)).toEqual(['İş Bankası']);
});

describe('yanıtı kaybolan ekleme', () => {
  const sendAndLose = async () => {
    await show();
    write('Tutar (₺)', '100');
    ledgerApi.createEntry.mockRejectedValueOnce(lost());
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Yapılmış olabilir; bu pencerede yeniden “Kaydet”e basmanız güvenlidir, ikinci kayıt oluşmaz.'
    );
    expect(onSaved).not.toHaveBeenCalled();
  };

  test('aynı requestId ile yeniden gönderilir', async () => {
    await sendAndLose();
    await press('Kaydet');
    const [first, second] = ledgerApi.createEntry.mock.calls.map(([body]) => body.requestId);
    expect(second).toBe(first);
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  // Aksi hâlde ekranda 1.000 yazarken defterde 100 kalır.
  test('tutar değiştirildiyse kayıtlı ilk deneme düzeltmeye açılır, yazılan değer korunur', async () => {
    await sendAndLose();
    write('Tutar (₺)', '1000');
    const saved = { ...ENTRY, id: 41, amount: 100, date: '2026-12-28', description: null, version: 0 };
    ledgerApi.createEntry.mockResolvedValue(saved);
    await press('Kaydet');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('İlk denemeniz 28.12.2026 tarihiyle ₺100,00 olarak');
    expect(field('Tutar (₺)')).toHaveValue('1000');

    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      41,
      expect.objectContaining({ amount: 1000, version: 0 })
    );
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('ilk deneme bu arada kilitlendiyse kayıtlı değerler ve sebep gösterilir', async () => {
    await sendAndLose();
    write('Tutar (₺)', '1000');
    ledgerApi.createEntry.mockResolvedValue({
      ...ENTRY,
      amount: 100,
      editable: false,
      lockReason: 'Bu satışın parası bankadan yatmış.',
    });
    await press('Kaydet');
    expect(field('Tutar (₺)')).toHaveValue('100,00');
    expect(field('Tutar (₺)')).toBeDisabled();
    expect(screen.getByText('Bu satışın parası bankadan yatmış.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
  });

  test('sonraki deneme açıkça reddedilirse sunucunun sebebi görünür', async () => {
    await sendAndLose();
    ledgerApi.createEntry.mockRejectedValueOnce(answered(400, 'VALIDATION_002', 'Pasif banka seçilemez.'));
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent(/^Pasif banka seçilemez\.$/);
  });

  test('ilk denemenin kaydedildiği anlaşıldıysa kapatmak "olabilir" uyarısı vermez', async () => {
    await sendAndLose();
    write('Tutar (₺)', '1000');
    ledgerApi.createEntry.mockResolvedValue({ ...ENTRY, amount: 100 });
    await press('Kaydet');
    await press('Vazgeç');
    expect(screen.queryByText(/kaydedilmiş olabilir/)).not.toBeInTheDocument();
    expect(onReload).toHaveBeenCalledTimes(1);
  });

  // Yeniden açılan pencerenin requestId'si yenidir; uyarılmayan kişi aynı alacağı ikinci kez girer.
  test('pencere kapatılırsa nereye bakılacağı söylenir ve sayfa verisi yenilenir', async () => {
    await sendAndLose();
    await press('Vazgeç');
    expect(
      screen.getByText(
        'Devreden alacak kaydedilmiş olabilir. Yeniden girmeden önce Banka takibi ekranında bankanın bekleyen listesine bakın.'
      )
    ).toBeInTheDocument();
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(onReload).toHaveBeenCalledTimes(1);
  });

  test('sunucu açıkça reddettiyse kapatmak veriyi yeniletmez', async () => {
    await show();
    write('Tutar (₺)', '100');
    ledgerApi.createEntry.mockRejectedValueOnce(answered(400, 'VALIDATION_002', 'Pasif banka seçilemez.'));
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent('Pasif banka seçilemez.');
    await press('Vazgeç');
    expect(screen.queryByText(/kaydedilmiş olabilir/)).not.toBeInTheDocument();
    expect(onReload).not.toHaveBeenCalled();
  });
});

test('çift tıklama tek istek gönderir', async () => {
  await show();
  write('Tutar (₺)', '100');
  ledgerApi.createEntry.mockReturnValue(new Promise(() => {}));
  const { form } = field('Tutar (₺)');
  fireEvent.submit(form);
  fireEvent.submit(form);
  expect(ledgerApi.createEntry).toHaveBeenCalledTimes(1);
});

describe('kayıtlı alacak', () => {
  test('kendi değerleriyle açılır ve kendi sürümüyle düzeltilir', async () => {
    await show({ entry: ENTRY });
    expect(field('Tutar (₺)')).toHaveValue('40.000,00');
    expect(screen.getByText('yonetici girdi, 20.12.2026 10:15')).toBeInTheDocument();
    write('Açıklama (isteğe bağlı)', ' Ekim satışları ');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(40, {
      type: 'OPENING_RECEIVABLE',
      amount: 40000,
      date: '2026-12-20',
      bankId: 5,
      description: 'Ekim satışları',
      version: 3,
    });
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('başkası değiştirdiyse güncel hâli yüklenir, kendiliğinden gönderilmez', async () => {
    await show({ entry: ENTRY });
    write('Tutar (₺)', '500');
    ledgerApi.updateEntry.mockRejectedValueOnce(stale());
    ledgerApi.entries.mockResolvedValue({ content: [{ ...ENTRY, amount: 45000, version: 4 }] });
    await press('Kaydet');
    expect(screen.getByRole('alert').textContent).toBe(
      'Bu kayıt siz açtıktan sonra değişti. Güncel hâli yüklendi, kontrol edip yeniden kaydedin.'
    );
    expect(field('Tutar (₺)')).toHaveValue('45.000,00');
    expect(onReload).toHaveBeenCalledTimes(1);
    expect(ledgerApi.updateEntry).toHaveBeenCalledTimes(1);

    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenLastCalledWith(
      40,
      expect.objectContaining({ amount: 45000, version: 4 })
    );
  });

  test('kayıt artık yoksa pencere sebebi söyleyerek kapanır', async () => {
    await show({ entry: ENTRY });
    ledgerApi.updateEntry.mockRejectedValueOnce(stale());
    ledgerApi.entries.mockResolvedValue({ content: [] });
    await press('Kaydet');
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(screen.getByText('Bu kayıt siz açtıktan sonra değişti ve artık listede yok.')).toBeInTheDocument();
  });

  test('güncel hâli alınamazsa pencere ve yazılanlar kalır', async () => {
    await show({ entry: ENTRY });
    write('Tutar (₺)', '500');
    ledgerApi.updateEntry.mockRejectedValueOnce(stale());
    ledgerApi.entries.mockRejectedValue(lost());
    await press('Kaydet');
    expect(onClose).not.toHaveBeenCalled();
    expect(field('Tutar (₺)')).toHaveValue('500');
    expect(screen.getByRole('alert')).toHaveTextContent(STALE);
  });

  test('iptal sebep ister ve ne olacağını söyler', async () => {
    await show({ entry: ENTRY });
    await press('Kaydı iptal et');
    expect(screen.getByRole('dialog', { name: 'Devreden alacağı iptal et' })).toHaveTextContent(
      '₺40.000,00 bankanın bekleyen toplamından düşer.'
    );
    expect(field('İptal sebebi')).toHaveFocus();
    await press('İptal et');
    expect(ledgerApi.cancelEntry).not.toHaveBeenCalled();
    write('İptal sebebi', 'İki kez girilmiş');
    await press('İptal et');
    expect(ledgerApi.cancelEntry).toHaveBeenCalledWith(40, { reason: 'İki kez girilmiş', version: 3 });
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('iptalden vazgeçince pencere kapanmaz, yazılanlar durur', async () => {
    await show({ entry: ENTRY });
    write('Tutar (₺)', '500');
    await press('Kaydı iptal et');
    fireEvent.keyDown(field('İptal sebebi'), { key: 'Escape' });
    expect(onClose).not.toHaveBeenCalled();
    expect(field('Tutar (₺)')).toHaveValue('500');
    await historyLoaded();
  });

  test('iptal ederken kayıt değişmişse önce güncel hâli gösterilir', async () => {
    await show({ entry: ENTRY });
    await press('Kaydı iptal et');
    write('İptal sebebi', 'Yanlış');
    ledgerApi.cancelEntry.mockRejectedValueOnce(stale());
    ledgerApi.entries.mockResolvedValue({ content: [{ ...ENTRY, amount: 45000, version: 4 }] });
    await press('İptal et');
    expect(field('Tutar (₺)')).toHaveValue('45.000,00');
    expect(screen.getByRole('alert').textContent).toBe(
      'Bu kayıt siz açtıktan sonra değişti. Güncel hâli yüklendi. Hâlâ gerekiyorsa yeniden iptal edin.'
    );
  });

  test('güncel hâli kilitliyse yeniden kaydetmesi söylenmez', async () => {
    await show({ entry: ENTRY });
    ledgerApi.updateEntry.mockRejectedValueOnce(stale());
    ledgerApi.entries.mockResolvedValue({
      content: [{ ...ENTRY, editable: false, lockReason: 'Önce banka ödemesini geri alın.', version: 4 }],
    });
    await press('Kaydet');
    expect(screen.getByRole('alert').textContent).toBe(
      'Bu kayıt siz açtıktan sonra değişti. Güncel hâli yüklendi.'
    );
    expect(screen.getByText('Önce banka ödemesini geri alın.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
  });

  test('kilitli kayıtta alanlar kapalıdır, sebep görünür, iptal edilemez', async () => {
    await show({ entry: { ...ENTRY, editable: false, lockReason: 'Önce banka ödemesini geri alın.' } });
    expect(screen.getByRole('dialog', { name: 'Devreden alacak kaydı' })).toBeInTheDocument();
    expect(screen.getByText('Önce banka ödemesini geri alın.')).toBeInTheDocument();
    ['Tutar (₺)', 'Tarih', 'Banka', 'Açıklama (isteğe bağlı)'].forEach((label) =>
      expect(field(label)).toBeDisabled()
    );
    expect(screen.queryByRole('button', { name: 'Kaydı iptal et' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Kapat' })).toBeEnabled();
  });

  test('geçmişte kimin neyi değiştirdiği okunur', async () => {
    ledgerApi.entryHistory.mockResolvedValue([
      {
        action: 'UPDATE',
        changedBy: 'zeynep',
        changedAt: '2026-12-21T09:05:00',
        reason: null,
        before: { amount: 4000, date: '2026-12-20', bankName: 'Ziraat Bankası', description: null },
        after: { amount: 40000, date: '2026-12-20', bankName: 'Ziraat Bankası', description: 'Kasım' },
      },
      {
        action: 'CANCEL',
        changedBy: 'ali',
        changedAt: '2026-12-22T11:00:00',
        reason: 'Mükerrer',
        before: {},
        after: null,
      },
    ]);
    await show({ entry: ENTRY });
    await waitFor(() => expect(screen.getAllByRole('listitem')).toHaveLength(2));
    const [update, cancel] = screen.getAllByRole('listitem').map((li) => li.textContent);
    expect(update).toContain('zeynep düzeltti, 21.12.2026 09:05');
    expect(update).toContain('Tutar: ₺4.000,00 → ₺40.000,00');
    expect(update).toContain('Açıklama: boş → Kasım');
    expect(update).not.toContain('Tarih');
    expect(cancel).toContain('ali iptal etti, 22.12.2026 11:00');
    expect(cancel).toContain('Sebep: Mükerrer');
  });

  test('geçmiş alınamazsa boş geçmiş sanılmaz, yeniden denenir', async () => {
    ledgerApi.entryHistory.mockRejectedValueOnce(answered(500, 'X', 'Geçmiş okunamadı.'));
    await show({ entry: ENTRY });
    expect(await screen.findByText('Geçmiş okunamadı.')).toBeInTheDocument();
    await press('Geçmişi yeniden yükle');
    expect(screen.getByText('Bu kayıt hiç değiştirilmedi.')).toBeInTheDocument();
  });
});
