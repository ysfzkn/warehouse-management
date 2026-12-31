import React, { useState } from 'react';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import CollectionModal from '../CollectionModal';
import { AdminToastProvider } from '../../AdminToast';
import { LedgerSetupProvider, useLedgerSetup } from '../../../hooks/useLedgerSetup';
import { ledgerApi } from '../../../utils/ledgerApi';

jest.mock('axios', () => ({ __esModule: true, default: {} }));

const TODAY = '2026-12-30';
const SETUP = {
  branches: [
    {
      id: 1,
      name: 'Merkez',
      active: true,
      level: 'MANAGE',
      registers: [{ id: 11, name: 'Ana Kasa', openingDate: '2026-12-01', active: true }],
    },
  ],
  banks: [{ id: 5, name: 'Ziraat Bankası', active: true, commissionRate: 2 }],
  categories: [],
};
/** 10.000 taksitli kalan, 2.000'erlik; ilk taksitin 500'ü ödenmiş. */
const PLAN = {
  planId: 70,
  type: 'SALE',
  date: '2026-12-10',
  customerName: 'Ayşe Yılmaz',
  customerPhone: null,
  description: 'Köşe koltuk',
  branchId: 1,
  branchName: 'Merkez',
  total: 12000,
  collected: 2500,
  remaining: 9500,
  instalmentCount: 5,
  paidCount: 0,
  nextDueDate: '2027-01-10',
  nextDueAmount: 1500,
  overdueAmount: 0,
  overdueDays: 0,
};
const COLLECTION = {
  id: 90,
  type: 'INSTALMENT_COLLECTION',
  method: 'CASH',
  planId: 70,
  date: '2026-12-20',
  createdAt: '2026-12-20T10:15:30',
  createdBy: 'ayse',
  amount: 500,
  branchId: 1,
  registerId: 11,
  registerName: 'Ana Kasa',
  counterRegisterId: null,
  bankId: null,
  bankName: null,
  expectedCommission: null,
  description: null,
  editable: true,
  lockReason: null,
  version: 3,
};
const pageOf = (content, totalElements = content.length) => ({
  content,
  totalPages: 1,
  totalElements,
  metadata: { totals: {} },
});

const onSaved = jest.fn();
const onClose = jest.fn();
const onReload = jest.fn();

const Page = (props) => {
  const { setup } = useLedgerSetup();
  const [open, setOpen] = useState(false);
  const closing = (callback) => () => {
    callback();
    setOpen(false);
  };
  return (
    <>
      <button type="button" onClick={() => setOpen(true)} disabled={!setup}>
        Aç
      </button>
      {open && (
        <CollectionModal
          type="INSTALMENT_COLLECTION"
          date={TODAY}
          onSaved={closing(onSaved)}
          onClose={closing(onClose)}
          onReload={onReload}
          {...props}
        />
      )}
    </>
  );
};
const show = async (props) => {
  render(
    <AdminToastProvider>
      <LedgerSetupProvider>
        <Page {...props} />
      </LedgerSetupProvider>
    </AdminToastProvider>
  );
  const opener = screen.getByRole('button', { name: 'Aç' });
  await waitFor(() => expect(opener).toBeEnabled());
  opener.focus();
  await act(async () => void fireEvent.click(opener));
};
const dialog = () => screen.getByRole('dialog');
const amount = () => screen.getByLabelText('Tutar (₺)');
const write = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const press = (name) => act(async () => void fireEvent.click(screen.getByRole('button', { name })));
const pick = (name) => fireEvent.click(screen.getByRole('radio', { name }));
const sent = () => ledgerApi.createEntry.mock.calls.map(([body]) => body);
const lost = () => new Error('Network Error');
const refused = (status, errorCode, message) =>
  Object.assign(new Error(message), { response: { status, data: { errorCode, message } } });

beforeEach(() => {
  Element.prototype.scrollIntoView = jest.fn();
  localStorage.clear();
  onReload.mockResolvedValue(undefined);
  [
    'me',
    'setup',
    'day',
    'plan',
    'plans',
    'createEntry',
    'updateEntry',
    'cancelEntry',
    'entryHistory',
    'customers',
  ].forEach((name) => jest.spyOn(ledgerApi, name));
  ledgerApi.me.mockResolvedValue({ admin: true, hasAccess: true, levels: {}, today: TODAY });
  ledgerApi.setup.mockResolvedValue(SETUP);
  ledgerApi.entryHistory.mockResolvedValue([]);
  ledgerApi.customers.mockResolvedValue([]);
  ledgerApi.plans.mockResolvedValue(pageOf([PLAN]));
  ledgerApi.plan.mockResolvedValue({ row: PLAN, collections: [COLLECTION], instalments: [] });
  ledgerApi.createEntry.mockImplementation(async (body) => ({ ...COLLECTION, ...body, version: 0 }));
  ledgerApi.updateEntry.mockImplementation(async (id, body) => ({ ...COLLECTION, ...body }));
});

describe('planı bilinen tahsilat', () => {
  test('sıradaki taksitin kalanıyla açılır, planın kimliğiyle kaydedilir', async () => {
    await show({ plan: PLAN });
    expect(dialog()).toHaveTextContent('Ayşe Yılmaz');
    expect(amount()).toHaveValue('1.500,00');
    expect(dialog()).toHaveTextContent('Kalan ₺8.000,00');
    await press('Kaydet');
    expect(sent()).toEqual([
      {
        requestId: expect.any(String),
        type: 'INSTALMENT_COLLECTION',
        planId: 70,
        method: 'CASH',
        bankId: null,
        expectedCommission: null,
        registerId: 11,
        amount: 1500,
        date: TODAY,
        description: null,
      },
    ]);
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('"Kalanın tamamı" kalanı yazar ve planın kapanacağını söyler', async () => {
    await show({ plan: PLAN });
    await press('Kalanın tamamı ₺9.500,00');
    expect(amount()).toHaveValue('9.500,00');
    expect(dialog()).toHaveTextContent('Kalan ₺0,00, plan tamamlanır.');
    await press('Bu taksit ₺1.500,00');
    expect(amount()).toHaveValue('1.500,00');
  });

  test('kalandan bir kuruş fazlası gönderilmez, tam kalan gönderilir', async () => {
    await show({ plan: PLAN });
    write('Tutar (₺)', '9500,01');
    expect(dialog()).toHaveTextContent('Kalandan ₺0,01 fazla.');
    await press('Kaydet');
    expect(sent()).toEqual([]);
    expect(dialog()).toHaveTextContent('Kalandan fazlası alınamaz. En çok ₺9.500,00 yazın.');
    write('Tutar (₺)', '9500');
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ amount: 9500 })]);
  });

  test('plandan önceki güne yazılmaz', async () => {
    await show({ plan: PLAN });
    write('Tarih', '2026-12-09');
    await press('Kaydet');
    expect(sent()).toEqual([]);
    expect(dialog()).toHaveTextContent('Plan 10.12.2026 tarihli.');
  });

  test('kartta bankanın oranıyla kesinti gönderilir', async () => {
    await show({ plan: PLAN });
    pick('Kredi kartı');
    await press('Kaydet');
    expect(sent()).toEqual([]);
    await act(async () => pick('Ziraat Bankası'));
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ method: 'CARD', bankId: 5, expectedCommission: 30 })]);
  });

  test('preset ödeme şeklini ve bankayı seçili getirir', async () => {
    await show({ plan: PLAN, preset: { method: 'TRANSFER', bankId: 5 } });
    expect(screen.getByRole('radio', { name: 'Havale' })).toBeChecked();
    expect(screen.getByRole('radio', { name: 'Ziraat Bankası' })).toBeChecked();
  });

  test('yanıtı kaybolan tahsilat aynı kimlikle yeniden gönderilir, ikinci kayıt sayılmaz', async () => {
    await show({ plan: PLAN });
    ledgerApi.createEntry.mockRejectedValueOnce(lost());
    await press('Kaydet');
    expect(screen.getByRole('alert')).toHaveTextContent('ikinci kayıt oluşmaz');
    await press('Kaydet');
    const [first, second] = sent();
    expect(second).toEqual(first);
    expect(onSaved).toHaveBeenCalledTimes(1);
  });
});

describe('bu arada başkası tahsilat girdiyse', () => {
  const refuse = async (row) => {
    await show({ plan: PLAN });
    ledgerApi.createEntry.mockRejectedValueOnce(refused(400, 'INVALID_VALUE', 'Planda ₺1.000,00 kaldı.'));
    ledgerApi.plan.mockResolvedValue({ row: { ...PLAN, ...row }, collections: [], instalments: [] });
    await press('Kaydet');
  };

  test('reddedilince plan yeniden okunur, kalan doğru yazar, yazılan tutar durur', async () => {
    await refuse({ collected: 11000, remaining: 1000, nextDueAmount: 1000 });
    expect(ledgerApi.plan).toHaveBeenCalledWith(70);
    expect(onReload).toHaveBeenCalledTimes(1);
    expect(screen.getByRole('alert')).toHaveTextContent('Planda ₺1.000,00 kaldı.');
    expect(amount()).toHaveValue('1.500,00');
    expect(dialog()).toHaveTextContent('En çok ₺1.000,00 yazın.');
    await press('Kalanın tamamı ₺1.000,00');
    await press('Kaydet');
    expect(sent().at(-1)).toMatchObject({ planId: 70, amount: 1000 });
  });

  test('plan kapandıysa sıfır liralık hazır tutar sunulmaz', async () => {
    await refuse({ collected: 12000, remaining: 0, nextDueDate: null, nextDueAmount: null });
    expect(dialog()).toHaveTextContent('Bu planın tamamı ödenmiş, tahsilat girilemez.');
    expect(screen.queryByRole('group', { name: 'Hazır tutarlar' })).not.toBeInTheDocument();
  });
});

const choosePlans = () => act(async () => pick('Taksit ödemesi'));

describe('plansız müşteri ödemesi', () => {
  test('plan seçilmeden kasaya yazılır; satışa eklenmediği söylenir', async () => {
    await show();
    expect(screen.getByRole('dialog', { name: 'Tahsilat ekle' })).toHaveTextContent(
      'Satış toplamına eklenmez.'
    );
    expect(screen.getByRole('radio', { name: 'Müşteri ödemesi' })).toBeChecked();
    expect(screen.getByRole('radio', { name: 'Kasa' })).toBeChecked();
    expect(screen.getByLabelText('Hangi kasa')).toHaveValue('11');
    expect(ledgerApi.plans).not.toHaveBeenCalled();
    write('Tutar (₺)', '5000');
    write('Müşteri adı soyadı', 'Murat Demir');
    await press('Kaydet');
    expect(sent()).toEqual([
      expect.objectContaining({
        type: 'INSTALMENT_COLLECTION',
        planId: null,
        method: 'CASH',
        registerId: 11,
        amount: 5000,
        customerName: 'Murat Demir',
        customerPhone: null,
      }),
    ]);
    expect(onSaved).toHaveBeenCalledTimes(1);
  });

  test('bankaya havaleyle girer, kasa sorulmaz', async () => {
    await show();
    write('Tutar (₺)', '750');
    write('Müşteri adı soyadı', 'Murat Demir');
    pick('Havale');
    expect(screen.queryByLabelText('Hangi kasa')).not.toBeInTheDocument();
    await act(async () => pick('Ziraat Bankası'));
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ method: 'TRANSFER', bankId: 5, branchId: 1 })]);
    expect(sent()[0]).not.toHaveProperty('registerId');
  });

  test('müşterinin adı yazılmadan gönderilmez', async () => {
    await show();
    write('Tutar (₺)', '100');
    await press('Kaydet');
    expect(sent()).toEqual([]);
    expect(dialog()).toHaveTextContent('Müşterinin adını soyadını yazın.');
  });

  test('seçilen planın tutarı müşteri ödemesine taşınmaz', async () => {
    await show();
    await choosePlans();
    await press(/Ayşe Yılmaz/);
    expect(amount()).toHaveValue('1.500,00');
    expect(screen.queryByRole('radio', { name: 'Müşteri ödemesi' })).not.toBeInTheDocument();
    await press('Başka plan seç');
    await act(async () => pick('Müşteri ödemesi'));
    expect(amount()).toHaveValue('');
    expect(dialog()).not.toHaveTextContent('Ayşe Yılmaz');
  });

  test('plan seçilmeden önce yazılan tutar taksitinkiyle değişmez', async () => {
    await show();
    write('Tutar (₺)', '750');
    await choosePlans();
    await press(/Ayşe Yılmaz/);
    expect(amount()).toHaveValue('750');
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ planId: 70, amount: 750 })]);
  });

  // Veli'nin tutarı Ayşe'nin taksidine yazılıyor, Veli'nin ödemesi hiç kaydedilmiyordu.
  test('yanıtı kaybolan taksitten sonra yazılan müşteri ödemesi taksidin üstüne yazılmaz', async () => {
    await show();
    await choosePlans();
    await press(/Ayşe Yılmaz/);
    ledgerApi.createEntry.mockRejectedValueOnce(lost());
    await press('Kaydet');
    await press('Başka plan seç');
    await act(async () => pick('Müşteri ödemesi'));
    write('Tutar (₺)', '400');
    write('Müşteri adı soyadı', 'Veli Ak');
    ledgerApi.createEntry.mockResolvedValue({ ...COLLECTION, customerName: 'Ayşe Yılmaz', amount: 1500 });
    await press('Kaydet');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent(
      'İlk denemeniz Ayşe Yılmaz için ₺1.500,00 olarak kaydedilmiş'
    );
    expect(amount()).toHaveValue('1.500,00');
  });

  test('yanıtı kaybolan müşteri ödemesinden sonra seçilen taksit onun üstüne yazılmaz', async () => {
    await show();
    write('Tutar (₺)', '400');
    write('Müşteri adı soyadı', 'Veli Ak');
    ledgerApi.createEntry.mockRejectedValueOnce(lost());
    await press('Kaydet');
    await choosePlans();
    await press(/Ayşe Yılmaz/);
    ledgerApi.createEntry.mockResolvedValue({
      ...COLLECTION,
      planId: null,
      customerName: 'Veli Ak',
      amount: 400,
    });
    await press('Kaydet');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('İlk denemeniz Veli Ak için ₺400,00');
    expect(screen.getByLabelText('Müşteri adı soyadı')).toHaveValue('Veli Ak');
  });

  test('kayıtlısı planı sorulmadan açılır, düzeltilir', async () => {
    await show({ entry: { ...COLLECTION, planId: null, customerName: 'Murat Demir', customerPhone: null } });
    expect(ledgerApi.plan).not.toHaveBeenCalled();
    expect(dialog()).not.toHaveTextContent('taksit planı');
    expect(screen.getByLabelText('Müşteri adı soyadı')).toHaveValue('Murat Demir');
    write('Tutar (₺)', '450');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      90,
      expect.objectContaining({ planId: null, amount: 450, customerName: 'Murat Demir', version: 3 })
    );
  });

  test('silinince paranın nereden düşeceğini söyler', async () => {
    await show({ entry: { ...COLLECTION, planId: null, customerName: 'Murat Demir' } });
    await press('Kaydı sil');
    expect(dialog()).toHaveTextContent('₺500,00 kasadaki nakitten düşer.');
  });
});

describe('plan seçimi', () => {
  // Bora'nın tutarı Ayşe'nin tahsilatına yazılıyor, Bora'nın ödemesi hiç kaydedilmiyordu.
  test('yanıtı kaybolan tahsilattan sonra başka plan seçilirse ilk kaydın üstüne yazılmaz', async () => {
    const bora = { ...PLAN, planId: 71, customerName: 'Bora Ak', nextDueAmount: 800 };
    ledgerApi.plans.mockResolvedValue(pageOf([PLAN, bora]));
    await show();
    await choosePlans();
    await press(/Ayşe Yılmaz/);
    ledgerApi.createEntry.mockRejectedValueOnce(lost());
    await press('Kaydet');
    await press('Başka plan seç');
    await press(/Bora Ak/);
    ledgerApi.createEntry.mockResolvedValue({ ...COLLECTION, customerName: 'Ayşe Yılmaz', amount: 1500 });
    await press('Kaydet');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent(
      'İlk denemeniz Ayşe Yılmaz için ₺1.500,00 olarak kaydedilmiş'
    );
    expect(screen.getByRole('alert')).toHaveTextContent('onu ayrıca girin');
    expect(amount()).toHaveValue('1.500,00');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      90,
      expect.objectContaining({ planId: 70, amount: 1500 })
    );
  });

  test('açık planlar aranır, seçilen planla pencere sürer ve odak açan düğmeye döner', async () => {
    await show();
    await choosePlans();
    expect(ledgerApi.plans).toHaveBeenLastCalledWith({ state: 'OPEN', page: 0, size: 10 });
    expect(screen.queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('Müşteri ara'), { target: { value: 'ayşe' } });
    await waitFor(() =>
      expect(ledgerApi.plans).toHaveBeenLastCalledWith({ state: 'OPEN', q: 'ayşe', page: 0, size: 10 })
    );
    await waitFor(() => expect(screen.queryByText('Yenileniyor…')).not.toBeInTheDocument());
    await press(/Ayşe Yılmaz/);
    expect(amount()).toHaveValue('1.500,00');
    expect(amount()).toHaveFocus();
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ planId: 70, amount: 1500 })]);
    expect(screen.getByRole('button', { name: 'Aç' })).toHaveFocus();
  });

  test('bir planda yazılan net, başka plan seçilince onun komisyonuna karışmaz', async () => {
    const bora = { ...PLAN, planId: 71, customerName: 'Bora Ak', nextDueAmount: 800 };
    ledgerApi.plans.mockResolvedValue(pageOf([PLAN, bora]));
    await show();
    await choosePlans();
    await press(/Ayşe Yılmaz/);
    pick('Kredi kartı');
    await act(async () => pick('Ziraat Bankası'));
    write('Hesaba geçecek (₺)', '700');
    await press('Başka plan seç');
    await press(/Bora Ak/);
    await press('Kaydet');
    expect(sent()).toEqual([expect.objectContaining({ planId: 71, amount: 800, expectedCommission: 16 })]);
  });

  test('"Başka plan seç" listeye döner', async () => {
    await show();
    await choosePlans();
    await press(/Ayşe Yılmaz/);
    await press('Başka plan seç');
    expect(screen.getByLabelText('Müşteri ara')).toBeInTheDocument();
  });

  test('boş ve hatalı liste ayrı görünür', async () => {
    ledgerApi.plans.mockRejectedValueOnce(lost());
    await show();
    await choosePlans();
    expect(screen.getByText('Taksit planları yüklenemedi')).toBeInTheDocument();
    ledgerApi.plans.mockResolvedValue(pageOf([]));
    await press(/dene/i);
    expect(await screen.findByText('Açık taksit planı yok.')).toBeInTheDocument();
  });

  test('sığmayan planlar olduğunu söyler', async () => {
    ledgerApi.plans.mockResolvedValue(pageOf([PLAN], 35));
    await show();
    await choosePlans();
    expect(dialog()).toHaveTextContent('35 plandan ilk 1 tanesi görünüyor.');
  });
});

describe('kayıtlı tahsilat', () => {
  test('planı okunur; en fazla, kalan ile kendi tutarının toplamı yazılabilir', async () => {
    await show({ entry: COLLECTION });
    expect(ledgerApi.plan).toHaveBeenCalledWith(70);
    write('Tutar (₺)', '10000,01');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).not.toHaveBeenCalled();
    write('Tutar (₺)', '10000');
    expect(dialog()).toHaveTextContent('Kalan ₺0,00');
    await press('Kaydet');
    expect(ledgerApi.updateEntry).toHaveBeenCalledWith(
      90,
      expect.objectContaining({ planId: 70, amount: 10000, version: 3 })
    );
  });

  test('plan okunamazsa sebebi yazar, yeniden denenir; kayıt yine görünür', async () => {
    ledgerApi.plan.mockRejectedValueOnce(lost());
    await show({ entry: COLLECTION });
    expect(amount()).toHaveValue('500,00');
    const problem = screen.getByRole('alert');
    expect(problem).toHaveTextContent('Taksit planı okunamadı.');
    await act(async () => void fireEvent.click(within(problem).getByRole('button')));
    expect(dialog()).toHaveTextContent('Ayşe Yılmaz');
  });

  test('görülmeyen mağazanın planı istenmez, yükleniyor denmez', async () => {
    await show({
      entry: { ...COLLECTION, planId: null, editable: false, lockReason: 'Plan başka mağazada.' },
    });
    expect(ledgerApi.plan).not.toHaveBeenCalled();
    expect(dialog()).toHaveTextContent('Bu tahsilatın taksit planını görme yetkiniz yok.');
    expect(dialog()).not.toHaveTextContent('Taksit planı yükleniyor');
  });

  test('iptal edilmiş planda yalnızca yetki eksikliği söylenmez', async () => {
    ledgerApi.plan.mockRejectedValue(refused(404, 'RESOURCE_001', 'Bulunamadı.'));
    await show({ entry: { ...COLLECTION, editable: false, lockReason: 'İptal edildi.' } });
    expect(dialog()).toHaveTextContent('taksit planı silinmiş ya da artık görme yetkiniz yok.');
  });

  test('iptal, planın kalanına ve kasaya etkisini söyler', async () => {
    ledgerApi.cancelEntry.mockResolvedValue({ ...COLLECTION, editable: false });
    await show({ entry: COLLECTION });
    await press('Kaydı sil');
    expect(dialog()).toHaveTextContent('₺500,00 planın kalanına geri eklenir ve kasadaki nakitten düşer.');
    write('Silme sebebi', 'Yanlış müşteri');
    await press('Sil');
    expect(ledgerApi.cancelEntry).toHaveBeenCalledWith(90, { reason: 'Yanlış müşteri', version: 3 });
  });

  test('kilitli kayıtta sebep yazar, hazır tutar ve kaydet yoktur', async () => {
    await show({ entry: { ...COLLECTION, editable: false, lockReason: 'Bu gün kapalı.' } });
    expect(dialog()).toHaveTextContent('Bu gün kapalı.');
    expect(amount()).toBeDisabled();
    expect(screen.queryByRole('group', { name: 'Hazır tutarlar' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Kaydet' })).not.toBeInTheDocument();
  });
});
