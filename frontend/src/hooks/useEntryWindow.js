import { useRef, useState } from 'react';
import { useAdminToast } from '../components/AdminToast';
import { formatDayTr, formatIsoDateTr } from '../utils/date';
import { ledgerApi } from '../utils/ledgerApi';
import { formatTRY } from '../utils/money';
import { freshlyLoaded, useLedgerSave } from './useLedgerSave';
import { useRequestId } from './useRequestId';

const MAY_BE_SAVED =
  'Kaydın yapılıp yapılmadığı öğrenilemedi. Yapılmış olabilir; bu pencerede yeniden “Kaydet”e basmanız ' +
  'güvenlidir, ikinci kayıt oluşmaz.';

/** Yalnızca istekte bulunur; kaydın kendisinde dönmez, onunla karşılaştırılamaz. */
const PLAN_FIELDS = ['downPayment', 'instalments'];
const planText = (body) => JSON.stringify(PLAN_FIELDS.map((field) => body[field] ?? null));

const sameValues = (entry, body) =>
  Object.keys(body)
    .filter((field) => !PLAN_FIELDS.includes(field))
    .every((field) => (entry[field] ?? null) === (body[field] ?? null));

const hasPlan = ({ type, method }) => method === 'INSTALMENT' || type === 'OPENING_INSTALMENT';

/**
 * Bir hareketin penceresi: ekleme, düzeltme, sebep yazarak iptal, yanıtı kaybolan ekleme, sürüm
 * çakışması ve kilitli kayıt. Görünümü EntryWindow çizer; pencere yalnızca alanlarını verir.
 *
 * - entry: düzeltilecek kayıt; yoksa yeni kayıt, alanları initialForm ile açılır
 * - formOf(entry): kaydın alan değerleri
 * - read(form): { body, problems }; body requestId ve version dışında gönderilecek her şey,
 *   problems alan başına hata metni (sorun yoksa boş)
 * - loadEntry(id): kaydın güncel hâli, artık yoksa null; okunamadıysa hata atar
 * - addedMessage: eklendi bildirimi; mayBeSavedWarning: yanıtsız eklemeden sonra kapatılınca uyarı
 * - shownDate: sayfada gösterilen gün; kayıt başka güne yazıldıysa bildirim o günü söyler
 * - onCreateRefused(errorCode): sunucu yeni kaydı açıkça reddedince; pencerenin dayandığı veri eskimiş olabilir
 * - onSaved: kayıttan ya da iptalden sonra; onReload: sayfadaki veri eskimiş olabilir
 */
export function useEntryWindow({
  entry,
  initialForm,
  formOf,
  read,
  loadEntry,
  addedMessage,
  mayBeSavedWarning,
  shownDate,
  onCreateRefused,
  onSaved,
  onClose,
  onReload,
}) {
  const toast = useAdminToast();
  const requestId = useRequestId();
  const { busy, error, setError, save, close, mayBeSaved } = useLedgerSave({ onClose, onReload });
  const [current, setCurrent] = useState(entry);
  const [form, setForm] = useState(() => (entry ? formOf(entry) : initialForm));
  const [tried, setTried] = useState(false);
  const [attempts, setAttempts] = useState(0);
  const [cancelling, setCancelling] = useState(false);
  const [reason, setReason] = useState('');
  // Kaydedilmiş olabilecek denemelerin planları; hangisinin yazıldığı yanıttan anlaşılmaz.
  const sentPlans = useRef(new Set());
  const { body, problems } = read(form);

  const askCancel = (asking) => {
    setError(null);
    setTried(false);
    setCancelling(asking);
  };
  const show = (fresh) => {
    setCurrent(fresh);
    setForm(formOf(fresh));
    askCancel(false);
  };
  const finish = (message) => {
    toast.success(message);
    onSaved();
  };
  /** Listede görünmeyecek kaydı kişi "olmadı" sanıp ikinci kez girmesin. */
  const finishOn = (message, date) =>
    finish(shownDate && date !== shownDate ? `${message} ${formatDayTr(date)} gününe yazıldı.` : message);

  const loadFresh = async (advice) => {
    let fresh;
    try {
      [fresh] = await Promise.all([loadEntry(current.id), onReload()]);
    } catch {
      return; // Sunucunun söylediği ve yazılanlar pencerede kalır.
    }
    if (!fresh) {
      toast.warning('Bu kayıt siz açtıktan sonra değişti ve artık listede yok.');
      onClose();
      return;
    }
    show(fresh);
    setError(freshlyLoaded(fresh.editable ? advice : '.'));
  };

  /** Sunucu aynı requestId için ilk kaydı döndürdü; ekrandaki değerler henüz deftere geçmedi. */
  const continueFromFirstAttempt = (saved) => {
    // Tahsilat sonradan plana bağlanamaz, plandan ayrılamaz; ekrandaki tutar başka müşterinin kaydına yazılmasın.
    if (body.type === 'INSTALMENT_COLLECTION' && (saved.planId ?? null) !== (body.planId ?? null)) {
      show(saved);
      setError(
        `İlk denemeniz ${saved.customerName ?? 'başka bir plan'} için ${formatTRY(saved.amount)} olarak ` +
          'kaydedilmiş, aşağıda o kayıt duruyor. Son yazdığınız tahsilat kaydedilmedi; bu pencereyi ' +
          'kapatıp onu ayrıca girin.'
      );
      return;
    }
    if (hasPlan(saved) || hasPlan(body)) {
      show(saved);
      setError(
        `İlk denemeniz ${formatTRY(saved.amount)} olarak kaydedilmiş, aşağıda o kayıt duruyor. Tutar ve plan ` +
          'burada değiştirilemez, başka ödeme şekli de taksitliye çevrilemez. Yanlışsa kaydı silip yeniden girin.'
      );
      return;
    }
    if (saved.editable) setCurrent(saved);
    else show(saved);
    setError(
      `İlk denemeniz ${formatIsoDateTr(saved.date)} tarihiyle ${formatTRY(saved.amount)} olarak kaydedilmiş. ` +
        (saved.editable ? 'Ekrandaki değerlerle düzeltmek için yeniden kaydedin.' : 'Artık düzeltilemez.')
    );
  };

  const create = async () => {
    const plan = planText(body);
    sentPlans.current.add(plan);
    const saved = await save(() => ledgerApi.createEntry({ requestId, ...body }), {
      unansweredMessage: MAY_BE_SAVED,
      // Günü başkası kapatmış; öteki retlerde sayfadaki veri eskimiş değildir.
      onRefused: (code) => {
        sentPlans.current.delete(plan);
        if (code === 'LEDGER_001') onReload();
        onCreateRefused?.(code);
      },
    });
    if (!saved) return;
    const samePlan = sentPlans.current.size === 1;
    if (mayBeSaved() && !(samePlan && sameValues(saved, body))) continueFromFirstAttempt(saved);
    else finishOn(addedMessage, saved.date);
  };

  const update = async () => {
    const { id, version } = current;
    const saved = await save(() => ledgerApi.updateEntry(id, { ...body, version }), {
      onStale: () => loadFresh(', kontrol edip yeniden kaydedin.'),
      onRefused: onReload,
    });
    if (saved) finishOn('Kayıt düzeltildi.', saved.date);
  };

  const submit = () => {
    setTried(true);
    setAttempts((count) => count + 1);
    if (Object.values(problems).some(Boolean)) return;
    if (current) update();
    else create();
  };

  const cancelEntry = async () => {
    setTried(true);
    if (!reason.trim()) return;
    const { id, version } = current;
    const cancelled = await save(() => ledgerApi.cancelEntry(id, { reason: reason.trim(), version }), {
      onStale: () => loadFresh('. Hâlâ gerekiyorsa yeniden silin.'),
      onRefused: onReload,
    });
    if (cancelled) finish('Kayıt silindi.');
  };

  /** Yeniden açılan pencere yeni requestId alır; uyarılmayan kişi aynı kaydı ikinci kez girebilir. */
  const closeWindow = () => {
    if (!current && mayBeSaved()) toast.warning(mayBeSavedWarning);
    close();
  };

  return {
    /** Düzeltilen kayıt; yeni kayıtta undefined, ilk denemenin kaydedildiği anlaşılınca o kayıt. */
    current,
    form,
    /** Formun şimdiki hâliyle gönderilecek istek. */
    body,
    change: (field) => (value) => setForm((old) => ({ ...old, [field]: value })),
    problems,
    tried,
    /** Kaydetme denemelerinin sayısı; usePlansOpen her denemede bir kez bakar. */
    attempts,
    locked: !!current && !current.editable,
    busy,
    error,
    submit,
    close: closeWindow,
    cancelling,
    askCancel,
    reason,
    setReason,
    cancelEntry,
  };
}
