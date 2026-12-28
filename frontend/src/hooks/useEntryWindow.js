import { useState } from 'react';
import { useAdminToast } from '../components/AdminToast';
import { formatIsoDateTr } from '../utils/date';
import { ledgerApi } from '../utils/ledgerApi';
import { formatTRY } from '../utils/money';
import { freshlyLoaded, useLedgerSave } from './useLedgerSave';
import { useRequestId } from './useRequestId';

const MAY_BE_SAVED =
  'Kaydın yapılıp yapılmadığı öğrenilemedi. Yapılmış olabilir; bu pencerede yeniden “Kaydet”e basmanız ' +
  'güvenlidir, ikinci kayıt oluşmaz.';

const sameValues = (entry, body) =>
  Object.keys(body).every((field) => (entry[field] ?? null) === (body[field] ?? null));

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
  const [cancelling, setCancelling] = useState(false);
  const [reason, setReason] = useState('');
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
    if (saved.editable) setCurrent(saved);
    else show(saved);
    setError(
      `İlk denemeniz ${formatIsoDateTr(saved.date)} tarihiyle ${formatTRY(saved.amount)} olarak kaydedilmiş. ` +
        (saved.editable ? 'Ekrandaki değerlerle düzeltmek için yeniden kaydedin.' : 'Artık düzeltilemez.')
    );
  };

  const create = async () => {
    const saved = await save(() => ledgerApi.createEntry({ requestId, ...body }), {
      unansweredMessage: MAY_BE_SAVED,
    });
    if (!saved) return;
    if (mayBeSaved() && !sameValues(saved, body)) continueFromFirstAttempt(saved);
    else finish(addedMessage);
  };

  const update = async () => {
    const { id, version } = current;
    const saved = await save(() => ledgerApi.updateEntry(id, { ...body, version }), {
      onStale: () => loadFresh(', kontrol edip yeniden kaydedin.'),
    });
    if (saved) finish('Kayıt düzeltildi.');
  };

  const submit = () => {
    setTried(true);
    if (Object.values(problems).some(Boolean)) return;
    if (current) update();
    else create();
  };

  const cancelEntry = async () => {
    setTried(true);
    if (!reason.trim()) return;
    const { id, version } = current;
    const cancelled = await save(() => ledgerApi.cancelEntry(id, { reason: reason.trim(), version }), {
      onStale: () => loadFresh('. Hâlâ gerekiyorsa yeniden iptal edin.'),
    });
    if (cancelled) finish('Kayıt iptal edildi.');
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
    change: (field) => (value) => setForm((old) => ({ ...old, [field]: value })),
    problems,
    tried,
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
