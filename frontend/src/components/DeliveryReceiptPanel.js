import React, { useCallback, useEffect, useRef, useState } from 'react';
import axios from 'axios';
import HandoverContentsEditModal, {
  clearReprintPending,
  contentsEditBlockReason,
  isReprintPending,
  markReprintPending,
} from './HandoverContentsEditModal';
import ReceiptEditHistory from './ReceiptEditHistory';
import ShortageConfirmDialog from './handover/ShortageConfirmDialog';
import { shortagesOf, toAcknowledgements } from '../utils/handover';

/**
 * Delivery receipt panel, shown inside the transfer detail modal.
 *
 * Covers the whole paper trail: issue the receipt, print or download it, record who
 * took delivery, and file the photograph of the signed page that comes back with the
 * driver.
 *
 * Handles both kinds of paper. A depot exit receipt (kind SERVICE_HANDOVER) was printed
 * when the goods were handed to a service company, before the driver was known, so its
 * signatories are the warehouse hand and the courier rather than the driver and the
 * customer — and it carries one more action: naming the carrier once that is settled.
 */

const STATUS_META = {
  ISSUED: {
    label: 'Düzenlendi',
    cls: 'bg-primary-subtle text-primary-emphasis border border-primary-subtle',
    icon: 'fa-file-invoice',
  },
  DELIVERED: {
    label: 'Teslim Edildi',
    cls: 'bg-success-subtle text-success-emphasis border border-success-subtle',
    icon: 'fa-circle-check',
  },
  CANCELLED: {
    label: 'İptal',
    cls: 'bg-danger-subtle text-danger-emphasis border border-danger-subtle',
    icon: 'fa-ban',
  },
};

const formatDateTime = (value) => {
  if (!value) return '-';
  try {
    return new Date(value).toLocaleString('tr-TR', {
      day: '2-digit',
      month: '2-digit',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
  } catch {
    return value;
  }
};

const formatSize = (bytes) => {
  if (!bytes && bytes !== 0) return '';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
};

/** Local datetime string the <input type="datetime-local"> control expects. */
const toLocalInput = (date) => {
  const pad = (n) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
};

const startOfDay = (value) => {
  const date = new Date(value);
  date.setHours(0, 0, 0, 0);
  return date;
};

/**
 * "Bugün teslim" / "Yarın teslim" / "3 gün gecikti" — planın durumu tek bakışta.
 *
 * <p>Gün farkı gün başlarından hesaplanıyor, saat farkından değil: bugün 09:00'da bakan
 * biri için bu akşam 18:00'deki teslimat "bugün", yarın 08:00'deki "yarın". Ham saat farkı
 * ikisine de "0 gün" derdi.</p>
 */
const planCountdown = (scheduledAt) => {
  if (!scheduledAt) return null;
  const days = Math.round((startOfDay(scheduledAt) - startOfDay(new Date())) / 86400000);
  if (days < 0) {
    const late = Math.abs(days);
    return { days, label: `${late} gün gecikti`, tone: 'danger', icon: 'fa-triangle-exclamation' };
  }
  if (days === 0) return { days, label: 'Bugün teslim', tone: 'danger', icon: 'fa-truck-fast' };
  if (days === 1) return { days, label: 'Yarın teslim', tone: 'warning', icon: 'fa-clock' };
  return { days, label: `${days} gün kaldı`, tone: 'warning', icon: 'fa-calendar-day' };
};

export default function DeliveryReceiptPanel({
  transfer,
  isAdmin = false,
  // Teslimi onaylamak siparişi ve kapıda ödemeyi de kapatabiliyor; stok giriş rolüne kapalı.
  canConfirmDelivery = true,
  autoFocus = false,
  onChanged,
  onTransferChanged,
}) {
  const transferId = transfer?.id;

  const [receipt, setReceipt] = useState(null);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState('');
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [showConfirmForm, setShowConfirmForm] = useState(false);
  const [confirmForm, setConfirmForm] = useState({
    deliveredByName: '',
    receivedByName: '',
    deliveredAt: toLocalInput(new Date()),
    note: '',
  });
  // Planlı teslimatın kapanışı ayrı bir form: aynı alanları soruyor ama farklı bir şey
  // yapıyor — bu kaydetme ürünleri stoktan düşürüyor. Teslim onayı formunu bu iş için
  // yeniden kullanmak, "sadece ismi düzeltiyorum" diye açılan formun stok hareketi
  // yaratmasına giden en kısa yol olurdu.
  const [showCompleteForm, setShowCompleteForm] = useState(false);
  const [completeForm, setCompleteForm] = useState({
    deliveredByName: '',
    receivedByName: '',
    deliveredAt: toLocalInput(new Date()),
    note: '',
  });
  // Sunucunun onay beklediği eksikler; doluyken soru penceresi açıktır.
  const [shortages, setShortages] = useState(null);
  const completeButtonRef = useRef(null);
  const [showRescheduleForm, setShowRescheduleForm] = useState(false);
  const [rescheduleForm, setRescheduleForm] = useState({ scheduledDeliveryAt: '', reason: '' });
  const [showCarrierForm, setShowCarrierForm] = useState(false);
  // The transfer prop comes from the list and is not re-fetched while this modal is open,
  // so after a successful assignment it would still claim the carrier is missing.
  const [carrierJustAssigned, setCarrierJustAssigned] = useState(false);
  const [carrierForm, setCarrierForm] = useState({
    driverName: '',
    driverTcId: '',
    driverPhone: '',
    vehiclePlate: '',
  });
  const [showContentsEdit, setShowContentsEdit] = useState(false);
  // Düzenlemeden sonra kalıcı uyarı: 4 saniyede kaybolan bir bildirim, elde kalan eski
  // kâğıdın artık geçersiz olduğunu söylemeye yetmez. Yeni nüsha basılınca kalkar. İşaret
  // makbuz arşiviyle ortak; düzenleme orada yapıldıysa burada da görünür.
  const [reprintNeeded, setReprintNeeded] = useState(false);
  const [showHistory, setShowHistory] = useState(false);
  const [historyVersion, setHistoryVersion] = useState(0);
  const fileInputRef = useRef(null);
  const panelRef = useRef(null);

  const load = useCallback(async () => {
    if (!transferId) return;
    setLoading(true);
    setError('');
    try {
      const res = await axios.get(`/api/admin/stock-transfers/${transferId}/receipt`);
      // 204 means the shipment has no receipt yet — not an error state.
      setReceipt(res.status === 204 ? null : res.data);
    } catch (e) {
      setError(e?.response?.data?.message || 'Makbuz bilgisi alınamadı.');
    } finally {
      setLoading(false);
    }
  }, [transferId]);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    setReprintNeeded(isReprintPending(receipt));
  }, [receipt]);

  // Makbuz düğmesinden açıldıysa paneli görünür yap. Veri geldikten sonra kaydırıyoruz,
  // aksi hâlde panel henüz tek satırken kaydırıp sonra büyüyor ve hedefi kaçırıyor.
  useEffect(() => {
    if (!autoFocus || loading || !panelRef.current) return undefined;
    const timer = setTimeout(() => {
      panelRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
    }, 150);
    return () => clearTimeout(timer);
  }, [autoFocus, loading]);

  useEffect(() => {
    if (!notice) return undefined;
    const timer = setTimeout(() => setNotice(''), 4000);
    return () => clearTimeout(timer);
  }, [notice]);

  /** @param handleError hatayı kendisi karşıladıysa `true` döndürür; genel hata yazılmaz */
  const runAction = async (key, fn, successMessage, handleError) => {
    setBusy(key);
    setError('');
    try {
      const result = await fn();
      if (successMessage) setNotice(successMessage);
      if (onChanged) onChanged();
      return result;
    } catch (e) {
      if (!handleError?.(e)) setError(e?.response?.data?.message || 'İşlem tamamlanamadı.');
      return null;
    } finally {
      setBusy('');
    }
  };

  const handleIssue = () =>
    runAction(
      'issue',
      async () => {
        const res = await axios.post(`/api/admin/stock-transfers/${transferId}/receipt`);
        setReceipt(res.data);
        return res.data;
      },
      receipt ? 'Makbuz yeniden basıldı.' : 'Makbuz düzenlendi.'
    );

  /**
   * Opens the printable page.
   *
   * The window is opened synchronously, before the request — a `window.open` after an
   * await is treated as an unrequested popup and blocked. The markup then arrives over
   * an authenticated request rather than a shareable link, so a page listing customer
   * names and addresses never lands in browser history.
   */
  const handlePrint = async () => {
    const printWindow = window.open('', '_blank');
    if (!printWindow) {
      setError('Yazdırma penceresi açılamadı. Tarayıcınızın açılır pencere engelini kontrol edin.');
      return;
    }
    printWindow.document.write(
      '<!doctype html><html lang="tr"><head><meta charset="utf-8"><title>Makbuz hazırlanıyor…</title></head><body style="font-family:sans-serif;padding:24px">Makbuz hazırlanıyor…</body></html>'
    );
    setBusy('print');
    setError('');
    try {
      const res = await axios.get(`/api/admin/stock-transfers/${transferId}/receipt/print`, {
        responseType: 'text',
      });
      printWindow.document.open();
      printWindow.document.write(res.data);
      printWindow.document.close();
      clearReprintPending(receipt?.id);
      setReprintNeeded(false);
      setTimeout(() => {
        try {
          printWindow.focus();
          printWindow.print();
        } catch {
          /* the page carries its own Yazdır button as a fallback */
        }
      }, 500);
    } catch (e) {
      printWindow.close();
      setError(e?.response?.data?.message || 'Makbuz açılamadı.');
    } finally {
      setBusy('');
    }
  };

  const handleDownload = () =>
    runAction('pdf', async () => {
      const res = await axios.get(`/api/admin/stock-transfers/${transferId}/receipt/pdf`, {
        responseType: 'blob',
      });
      const url = window.URL.createObjectURL(new Blob([res.data], { type: 'application/pdf' }));
      const link = document.createElement('a');
      link.href = url;
      link.download = `makbuz-${receipt?.receiptNo || transferId}.pdf`;
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.URL.revokeObjectURL(url);
      clearReprintPending(receipt?.id);
      setReprintNeeded(false);
    });

  const handleContentsSaved = (result) => {
    setShowContentsEdit(false);
    if (result?.receipt) {
      markReprintPending(result.receipt);
      setReceipt(result.receipt);
    }
    setReprintNeeded(true);
    // Yeni kayıt hemen görünsün: geçmiş açılıyor ve tazeleniyor.
    setShowHistory(true);
    setHistoryVersion((v) => v + 1);
    setError('');
    setNotice('Çıkış makbuzu güncellendi.');
    if (onChanged) onChanged();
    // Detay modalindeki ürün listesi ve depo adı da bu yanıtla tazeleniyor.
    if (result?.transfer && onTransferChanged) onTransferChanged(result.transfer);
  };

  const openConfirmForm = () => {
    // Geriye dönük makbuzlarda tarih önemli: sevkiyat geçen ay çıktıysa formun bugünü
    // önermesi, tam da malın ne zaman el değiştirdiğini kaydetmek için var olan belgeye
    // yanlış tarih yazdırır. Sırayla: daha önce girilmiş tarih, sevkiyatın tamamlanma
    // tarihi, en son bugün.
    const existing = receipt?.deliveredAt || transfer?.completedDate || null;
    setConfirmForm({
      deliveredByName: receipt?.deliveredByName || transfer?.driverName || '',
      receivedByName: receipt?.receivedByName || '',
      deliveredAt: toLocalInput(existing ? new Date(existing) : new Date()),
      note: receipt?.receivedByNote || '',
    });
    setShowConfirmForm(true);
  };

  const handleConfirm = async (event) => {
    event.preventDefault();
    if (!confirmForm.receivedByName.trim()) {
      setError('Teslim alan kişinin adı soyadı zorunludur.');
      return;
    }
    const saved = await runAction(
      'confirm',
      async () => {
        const res = await axios.post(`/api/admin/stock-transfers/${transferId}/receipt/confirm`, {
          deliveredByName: confirmForm.deliveredByName.trim() || null,
          receivedByName: confirmForm.receivedByName.trim(),
          deliveredAt: confirmForm.deliveredAt ? `${confirmForm.deliveredAt}:00` : null,
          note: confirmForm.note.trim() || null,
        });
        setReceipt(res.data);
        return res.data;
      },
      'Teslimat onaylandı.'
    );
    if (saved) setShowConfirmForm(false);
  };

  const openCompleteForm = () => {
    setCompleteForm({
      deliveredByName: receipt?.deliveredByName || transfer?.driverName || transfer?.handedOverBy || '',
      receivedByName: receipt?.receivedByName || '',
      // Teslim anı varsayılan olarak "şimdi". Planlanan tarih önerilmiyor: teslimat
      // genellikle planlanan saatte değil, gün içinde bir başka saatte yapılıyor ve
      // kâğıda yazılması gereken, olanın tarihi.
      deliveredAt: toLocalInput(new Date()),
      note: '',
    });
    setShowCompleteForm(true);
  };

  /**
   * Planlı teslimatı kapatır — ürünler stoktan <b>bu adımda</b> düşer.
   *
   * <p>Tek istek: stok düşümü ve makbuzun imza kaydı sunucuda aynı işlemde yapılıyor.
   * İkiye bölünseydi ikinci çağrının hatası, stoğu düşmüş ama teslim alanı boş bir kayıt
   * bırakırdı.</p>
   */
  const handleCompleteScheduled = (event) => {
    event.preventDefault();
    if (!completeForm.receivedByName.trim()) {
      setError('Teslim alan kişinin adı soyadı zorunludur.');
      return;
    }
    completeScheduled([]);
  };

  /** @param acknowledgedShortages kullanıcının pencerede görüp onayladığı eksikler */
  const completeScheduled = async (acknowledgedShortages) => {
    const saved = await runAction(
      'complete',
      async () => {
        const res = await axios.post(`/api/admin/stock-transfers/${transferId}/scheduled-delivery/complete`, {
          deliveredByName: completeForm.deliveredByName.trim() || null,
          receivedByName: completeForm.receivedByName.trim(),
          deliveredAt: completeForm.deliveredAt ? `${completeForm.deliveredAt}:00` : null,
          note: completeForm.note.trim() || null,
          acknowledgedShortages,
        });
        if (res.data?.receipt) setReceipt(res.data.receipt);
        return res.data;
      },
      'Teslimat tamamlandı, ürünler stoktan düşüldü.',
      (e) => {
        const missing = shortagesOf(e);
        setShortages(missing);
        return Boolean(missing);
      }
    );
    if (saved) {
      setShortages(null);
      setShowCompleteForm(false);
      // Sevkiyatın yeni hâli listeye ve modalin kendi kopyasına geri veriliyor; aksi
      // hâlde panel hâlâ "planlı teslimat bekliyor" göstermeye devam ederdi.
      if (saved.transfer && onTransferChanged) onTransferChanged(saved.transfer);
    }
  };

  const openRescheduleForm = () => {
    const current = transfer?.scheduledDeliveryAt;
    setRescheduleForm({
      scheduledDeliveryAt: current ? toLocalInput(new Date(current)) : toLocalInput(new Date()),
      reason: '',
    });
    setShowRescheduleForm(true);
  };

  /** Tarihi değiştirir. Stoğa dokunmaz: mal zaten rezervede ve rezervede kalıyor. */
  const handleReschedule = async (event) => {
    event.preventDefault();
    if (!rescheduleForm.scheduledDeliveryAt) {
      setError('Yeni teslim tarihini girin.');
      return;
    }
    if (new Date(rescheduleForm.scheduledDeliveryAt).getTime() <= Date.now()) {
      setError('Yeni teslim tarihi gelecekte olmalıdır.');
      return;
    }
    const saved = await runAction(
      'reschedule',
      async () => {
        const res = await axios.put(`/api/admin/stock-transfers/${transferId}/scheduled-delivery`, {
          scheduledDeliveryAt: `${rescheduleForm.scheduledDeliveryAt}:00`,
          reason: rescheduleForm.reason.trim() || null,
        });
        return res.data;
      },
      'Teslim tarihi güncellendi. Makbuzdaki tarihi yenilemek için “Yeniden Bas”.'
    );
    if (saved) {
      setShowRescheduleForm(false);
      if (onTransferChanged) onTransferChanged(saved);
    }
  };

  /**
   * Records the carrier of a shipment that went out on a depot exit receipt.
   *
   * Does not move stock — the goods left when the receipt was issued. This is the button
   * that "now I know who is driving" has to land on; creating a fresh transfer instead
   * would take the same goods off the shelf a second time.
   */
  const handleAssignCarrier = async (event) => {
    event.preventDefault();
    const { driverName, driverTcId, driverPhone, vehiclePlate } = carrierForm;
    if (!driverName.trim() || !driverTcId.trim() || !driverPhone.trim() || !vehiclePlate.trim()) {
      setError('Şoför adı, TC kimlik no, telefon ve plaka zorunludur.');
      return;
    }
    if (!/^[0-9]{11}$/.test(driverTcId.trim())) {
      setError('TC kimlik no 11 haneli olmalıdır.');
      return;
    }
    const saved = await runAction(
      'carrier',
      async () => {
        const res = await axios.put(`/api/admin/stock-transfers/${transferId}/carrier`, {
          driverName: driverName.trim(),
          driverTcId: driverTcId.trim(),
          driverPhone: driverPhone.trim(),
          vehiclePlate: vehiclePlate.trim().toLocaleUpperCase('tr-TR'),
        });
        return res.data;
      },
      'Taşıyıcı bilgisi kaydedildi. Makbuzu güncel bilgilerle basmak için “Yeniden Bas”.'
    );
    if (saved) {
      setShowCarrierForm(false);
      setCarrierJustAssigned(true);
      // Hand the updated shipment back so the list row and the modal's own copy stop
      // claiming the carrier is missing. Passing the DTO rather than asking the caller to
      // refetch is deliberate: a refetch that re-renders the page would take this panel
      // with it, mid-conversation.
      if (onTransferChanged) onTransferChanged(saved);
    }
  };

  const handleUpload = (file) => {
    if (!file) return;
    const form = new FormData();
    form.append('file', file);
    runAction(
      'upload',
      async () => {
        const res = await axios.post(`/api/admin/stock-transfers/${transferId}/receipt/attachments`, form, {
          headers: { 'Content-Type': 'multipart/form-data' },
        });
        setReceipt(res.data);
      },
      'İmzalı nüsha yüklendi.'
    );
  };

  const handleDeleteAttachment = (attachmentId) => {
    if (!window.confirm('Bu dosya kalıcı olarak silinecek. Emin misiniz?')) return;
    runAction(
      `del-${attachmentId}`,
      async () => {
        await axios.delete(`/api/admin/delivery-receipts/attachments/${attachmentId}`);
        await load();
      },
      'Dosya silindi.'
    );
  };

  if (!transferId) return null;

  const status = STATUS_META[receipt?.status] || STATUS_META.ISSUED;
  const anyBusy = Boolean(busy);
  // A depot exit receipt: printed when the goods were handed to a service company, before
  // the carrier was known. Different title, different signatories, one copy.
  const isHandover = receipt?.kind === 'SERVICE_HANDOVER';
  const carrierPending = Boolean(transfer?.carrierPending) && !carrierJustAssigned;
  const documentLabel = isHandover ? 'Depo Çıkış Makbuzu' : 'Teslimat Makbuzu';

  // Planlı teslimat, sevkiyatın kendi alanından okunuyor — makbuzunkinden değil. Makbuz
  // basıldığı andaki tarihi donduruyor; tarih sonradan ertelendiyse panelin göstermesi
  // gereken güncel plan, müşterinin elindeki kâğıttaki eski tarih değil.
  const scheduledAt = transfer?.scheduledDeliveryAt || null;
  const transferClosed = transfer?.status === 'COMPLETED' || transfer?.status === 'CANCELLED';
  const planOpen = Boolean(scheduledAt) && !transferClosed;
  const countdown = planOpen ? planCountdown(scheduledAt) : null;

  // İçerik düzenleme: yalnızca yöneticide ve depo çıkışında. Engelli durumlarda düğme
  // gizlenmiyor, nedenini söyleyerek pasif kalıyor — "neden düzenleyemiyorum" sorusu
  // ekranda cevaplanmalı.
  const canSeeContentsEdit =
    isAdmin && isHandover && receipt?.status !== 'CANCELLED' && transfer?.status !== 'CANCELLED';
  const contentsEditBlocked = contentsEditBlockReason(transfer);

  return (
    <div className="border rounded-3 p-3 mt-3" ref={panelRef}>
      <div className="d-flex justify-content-between align-items-start flex-wrap gap-2 mb-2">
        <div>
          <small className="text-muted text-uppercase d-block">{documentLabel}</small>
          {receipt ? (
            <div className="d-flex align-items-center gap-2 flex-wrap mt-1">
              <span className="fw-bold">{receipt.receiptNo}</span>
              <span className={`badge rounded-pill ${status.cls}`}>
                <i className={`fas ${status.icon} me-1`}></i>
                {status.label}
              </span>
              {isHandover && (
                <span className="badge rounded-pill bg-info-subtle text-info-emphasis border border-info-subtle">
                  <i className="fas fa-file-export me-1"></i>
                  Tek nüsha
                </span>
              )}
              {countdown && (
                <span
                  className={`badge rounded-pill bg-${countdown.tone}-subtle text-${countdown.tone}-emphasis border border-${countdown.tone}-subtle`}
                  title={`Planlanan teslim: ${formatDateTime(scheduledAt)}`}
                >
                  <i className={`fas ${countdown.icon} me-1`}></i>
                  {countdown.label}
                </span>
              )}
              {carrierPending && (
                <span className="badge rounded-pill bg-warning-subtle text-warning-emphasis border border-warning-subtle">
                  <i className="fas fa-user-clock me-1"></i>
                  Taşıyıcı bekliyor
                </span>
              )}
              {receipt.revision > 1 && (
                <span className="badge rounded-pill bg-warning-subtle text-warning-emphasis border border-warning-subtle">
                  {receipt.revision}. basım
                </span>
              )}
              {receipt.signedCopyOnFile ? (
                <span className="badge rounded-pill bg-success-subtle text-success-emphasis border border-success-subtle">
                  <i className="fas fa-paperclip me-1"></i>
                  İmzalı nüsha var
                </span>
              ) : (
                <span className="badge rounded-pill bg-secondary-subtle text-secondary-emphasis border border-secondary-subtle">
                  <i className="fas fa-hourglass-half me-1"></i>
                  İmzalı nüsha bekleniyor
                </span>
              )}
            </div>
          ) : (
            <div className="small text-muted mt-1">Bu sevkiyat için henüz makbuz düzenlenmemiş.</div>
          )}
        </div>

        <div className="d-flex gap-2 flex-wrap">
          {!receipt && (
            <button
              type="button"
              className="btn btn-sm btn-primary"
              disabled={anyBusy || loading}
              onClick={handleIssue}
            >
              <i
                className={`fas ${busy === 'issue' ? 'fa-spinner fa-spin' : 'fa-file-circle-plus'} me-1`}
              ></i>
              Makbuz Düzenle
            </button>
          )}
          {receipt && (
            <>
              <button
                type="button"
                className="btn btn-sm btn-primary"
                disabled={anyBusy}
                onClick={handlePrint}
              >
                <i className={`fas ${busy === 'print' ? 'fa-spinner fa-spin' : 'fa-print'} me-1`}></i>
                Yazdır
              </button>
              <button
                type="button"
                className="btn btn-sm btn-outline-primary"
                disabled={anyBusy}
                onClick={handleDownload}
              >
                <i className={`fas ${busy === 'pdf' ? 'fa-spinner fa-spin' : 'fa-file-pdf'} me-1`}></i>
                PDF İndir
              </button>
              <button
                type="button"
                className="btn btn-sm btn-outline-secondary"
                disabled={anyBusy}
                title="Şoför veya adres değiştiyse makbuzu güncel bilgilerle yeniden basar. Numara değişmez."
                onClick={handleIssue}
              >
                <i className={`fas ${busy === 'issue' ? 'fa-spinner fa-spin' : 'fa-rotate'} me-1`}></i>
                Yeniden Bas
              </button>
              {canSeeContentsEdit && (
                // Pasif düğme title göstermiyor; açıklama sarmalayıcıda duruyor.
                <span
                  title={
                    contentsEditBlocked ||
                    'Çıkış deposunu, ürünleri ve elle fiş numarasını düzeltir; stok farkı otomatik işlenir.'
                  }
                >
                  <button
                    type="button"
                    className="btn btn-sm btn-outline-warning"
                    disabled={anyBusy || Boolean(contentsEditBlocked)}
                    onClick={() => setShowContentsEdit(true)}
                  >
                    <i className="fas fa-pen-to-square me-1"></i>
                    İçeriği Düzenle
                  </button>
                </span>
              )}
            </>
          )}
        </div>
      </div>

      {loading && (
        <div className="small text-muted">
          <i className="fas fa-spinner fa-spin me-1"></i>
          Yükleniyor…
        </div>
      )}

      {error && (
        <div className="alert alert-danger py-2 px-3 small mb-2">
          <i className="fas fa-triangle-exclamation me-1"></i>
          {error}
        </div>
      )}
      {notice && (
        <div className="alert alert-success py-2 px-3 small mb-2">
          <i className="fas fa-circle-check me-1"></i>
          {notice}
        </div>
      )}
      {reprintNeeded && receipt && (
        <div className="alert alert-warning py-2 px-3 small mb-2 d-flex flex-wrap align-items-center justify-content-between gap-2">
          <span>
            <i className="fas fa-print me-1"></i>
            Makbuz <strong>{receipt.revision}. basım</strong> olarak güncellendi. Daha önce basılmış kâğıt
            artık geçersiz; yeni nüshayı yazdırıp imzalatın.
          </span>
          <button type="button" className="btn btn-sm btn-warning" disabled={anyBusy} onClick={handlePrint}>
            <i className={`fas ${busy === 'print' ? 'fa-spinner fa-spin' : 'fa-print'} me-1`}></i>
            Yeni Nüshayı Yazdır
          </button>
        </div>
      )}
      {canSeeContentsEdit && contentsEditBlocked && (
        <div className="small text-muted mb-2">
          <i className="fas fa-lock me-1"></i>
          İçerik düzenlenemez: {contentsEditBlocked}
        </div>
      )}

      {/* ── Planlı teslimat ──
          Panelin en üstünde ve makbuz bilgilerinden önce, çünkü bu sevkiyatta yapılacak
          iş bu: mal hâlâ depoda ve stok teslimat kapatılana kadar düşmüyor. Aşağıda,
          "İmzalı Nüsha" bölümünün yanında dursaydı, teslimatı kapatmak arşivleme kadar
          rutin bir işmiş gibi okunurdu — oysa stoğu hareket ettiren tek adım o. */}
      {planOpen && (
        <div
          className={`border rounded-3 p-3 mb-3 border-${countdown.tone}-subtle bg-${countdown.tone}-subtle`}
        >
          <div className="d-flex flex-wrap align-items-start justify-content-between gap-2">
            <div>
              <div className={`small text-uppercase fw-semibold text-${countdown.tone}-emphasis`}>
                <i className={`fas ${countdown.icon} me-1`}></i>
                Planlanan Teslimat · {countdown.label}
              </div>
              <div className="fw-bold fs-6 mt-1">{formatDateTime(scheduledAt)}</div>
              <div className="small text-muted mt-1">
                Ürünler rezervede; stoktan <strong>teslimat tamamlanınca</strong> düşer.
              </div>
            </div>
            {!showCompleteForm && !showRescheduleForm && (
              <div className="d-flex gap-2 flex-wrap">
                <button
                  type="button"
                  className="btn btn-sm btn-success"
                  disabled={anyBusy}
                  onClick={openCompleteForm}
                >
                  <i className="fas fa-box-open me-1"></i>
                  Teslimatı Tamamla
                </button>
                <button
                  type="button"
                  className="btn btn-sm btn-outline-secondary"
                  disabled={anyBusy}
                  onClick={openRescheduleForm}
                  title="Teslim tarihini değiştirir; stoğa dokunmaz"
                >
                  <i className="fas fa-calendar-days me-1"></i>
                  Tarihi Değiştir
                </button>
              </div>
            )}
          </div>

          {showCompleteForm && (
            <form className="border rounded-3 p-3 bg-white mt-3" onSubmit={handleCompleteScheduled}>
              <div className="alert alert-success py-2 px-3 small mb-3">
                <i className="fas fa-boxes-stacked me-1"></i>
                Kaydettiğinizde ürünler <strong>stoktan düşülecek</strong> ve sevkiyat tamamlanacak. Bu işlem
                geri alınamaz; yanlışlıkla kapatılan bir teslimat ancak iade kaydıyla düzeltilir.
              </div>
              <fieldset className="row g-2" disabled={anyBusy}>
                <div className="col-md-6">
                  <label className="form-label small mb-1">Teslim Eden (Adı Soyadı)</label>
                  <input
                    type="text"
                    className="form-control form-control-sm"
                    value={completeForm.deliveredByName}
                    onChange={(e) =>
                      setCompleteForm((prev) => ({ ...prev, deliveredByName: e.target.value }))
                    }
                    placeholder="Malı götüren kişi"
                  />
                </div>
                <div className="col-md-6">
                  <label className="form-label small mb-1">
                    Teslim Alan (Adı Soyadı) <span className="text-danger">*</span>
                  </label>
                  <input
                    type="text"
                    className="form-control form-control-sm"
                    required
                    value={completeForm.receivedByName}
                    onChange={(e) => setCompleteForm((prev) => ({ ...prev, receivedByName: e.target.value }))}
                    placeholder="Makbuzu imzalayan kişi"
                  />
                </div>
                <div className="col-md-6">
                  <label className="form-label small mb-1">Teslim Tarihi</label>
                  <input
                    type="datetime-local"
                    className="form-control form-control-sm"
                    value={completeForm.deliveredAt}
                    max={toLocalInput(new Date())}
                    onChange={(e) => setCompleteForm((prev) => ({ ...prev, deliveredAt: e.target.value }))}
                  />
                </div>
                <div className="col-md-6">
                  <label className="form-label small mb-1">Not</label>
                  <input
                    type="text"
                    className="form-control form-control-sm"
                    maxLength={500}
                    value={completeForm.note}
                    onChange={(e) => setCompleteForm((prev) => ({ ...prev, note: e.target.value }))}
                    placeholder="İsteğe bağlı"
                  />
                </div>
              </fieldset>
              <div className="d-flex gap-2 mt-3">
                <button
                  ref={completeButtonRef}
                  type="submit"
                  className="btn btn-sm btn-success"
                  disabled={anyBusy}
                >
                  <i className={`fas ${busy === 'complete' ? 'fa-spinner fa-spin' : 'fa-check'} me-1`}></i>
                  Teslimatı Kaydet ve Stoktan Düş
                </button>
                <button
                  type="button"
                  className="btn btn-sm btn-light"
                  disabled={anyBusy}
                  onClick={() => setShowCompleteForm(false)}
                >
                  Vazgeç
                </button>
              </div>
            </form>
          )}

          {showRescheduleForm && (
            <form className="border rounded-3 p-3 bg-white mt-3" onSubmit={handleReschedule}>
              <div className="small text-muted mb-2">
                <i className="fas fa-circle-info me-1"></i>
                Stoğa dokunulmaz, rezervasyon devam eder. Hatırlatmalar yeni tarihe göre yeniden kurulur.
              </div>
              <div className="row g-2">
                <div className="col-md-5">
                  <label className="form-label small mb-1">
                    Yeni Teslim Tarihi <span className="text-danger">*</span>
                  </label>
                  <input
                    type="datetime-local"
                    className="form-control form-control-sm"
                    required
                    min={toLocalInput(new Date())}
                    value={rescheduleForm.scheduledDeliveryAt}
                    onChange={(e) =>
                      setRescheduleForm((prev) => ({
                        ...prev,
                        scheduledDeliveryAt: e.target.value,
                      }))
                    }
                  />
                </div>
                <div className="col-md-7">
                  <label className="form-label small mb-1">Sebep</label>
                  <input
                    type="text"
                    className="form-control form-control-sm"
                    maxLength={300}
                    value={rescheduleForm.reason}
                    onChange={(e) => setRescheduleForm((prev) => ({ ...prev, reason: e.target.value }))}
                    placeholder="Müşteri talebi, araç yok, adres değişikliği…"
                  />
                </div>
              </div>
              <div className="d-flex gap-2 mt-3">
                <button type="submit" className="btn btn-sm btn-warning" disabled={anyBusy}>
                  <i className={`fas ${busy === 'reschedule' ? 'fa-spinner fa-spin' : 'fa-check'} me-1`}></i>
                  Tarihi Güncelle
                </button>
                <button
                  type="button"
                  className="btn btn-sm btn-light"
                  disabled={anyBusy}
                  onClick={() => setShowRescheduleForm(false)}
                >
                  Vazgeç
                </button>
              </div>
            </form>
          )}
        </div>
      )}

      {receipt && (
        <>
          <div className="row g-2 small mt-1">
            <div className="col-sm-6 col-lg-3">
              <div className="text-muted">Düzenleyen</div>
              <div className="fw-semibold">{receipt.issuedBy || '-'}</div>
              <div className="text-muted">{formatDateTime(receipt.issuedAt)}</div>
            </div>
            <div className="col-sm-6 col-lg-3">
              <div className="text-muted">{isHandover ? 'Depodan Veren' : 'Teslim Eden'}</div>
              <div className="fw-semibold">
                {(isHandover ? receipt.handedOverByName : receipt.deliveredByName) || '-'}
              </div>
            </div>
            <div className="col-sm-6 col-lg-3">
              <div className="text-muted">{isHandover ? 'Devralan Servis' : 'Teslim Alan'}</div>
              <div className="fw-semibold">
                {(isHandover ? receipt.handoverToName : receipt.receivedByName) || '—'}
              </div>
              {isHandover && receipt.handoverToPhone && (
                <div className="text-muted">{receipt.handoverToPhone}</div>
              )}
            </div>
            <div className="col-sm-6 col-lg-3">
              <div className="text-muted">
                {receipt.scheduledDeliveryAt ? 'Belge Tarihi' : isHandover ? 'Çıkış Tarihi' : 'Teslim Tarihi'}
              </div>
              <div className="fw-semibold">
                {formatDateTime(
                  receipt.scheduledDeliveryAt || isHandover ? receipt.transferDate : receipt.deliveredAt
                )}
              </div>
            </div>
            {receipt.paperSlipNo && (
              <div className="col-sm-6 col-lg-3">
                <div className="text-muted">Elle Fiş No</div>
                <div className="fw-semibold text-break">{receipt.paperSlipNo}</div>
              </div>
            )}
            {/* Kapanmış planlı teslimatta iki tarih birlikte okunmalı: planlanan ve
                gerçekleşen. Gecikme ancak ikisi yan yanayken görünür. */}
            {receipt.scheduledDeliveryAt && (
              <div className="col-sm-6 col-lg-3">
                <div className="text-muted">Planlanan Teslim</div>
                <div className="fw-semibold">
                  {formatDateTime(scheduledAt || receipt.scheduledDeliveryAt)}
                </div>
                {receipt.deliveredAt && (
                  <div className="text-muted">Gerçekleşen: {formatDateTime(receipt.deliveredAt)}</div>
                )}
              </div>
            )}
          </div>

          {receipt.receivedByNote && (
            <div className="small text-muted mt-2">
              <i className="fas fa-comment-dots me-1"></i>
              {receipt.receivedByNote}
            </div>
          )}

          {/* ── Taşıyıcı bilgisi ──
              Sadece taşıyıcısı eksik çıkışlarda ve yalnızca yöneticide görünür; uç nokta da
              yönetici korumalı. Teslim onayının üstünde, çünkü sıradaki adım bu. */}
          {carrierPending && isAdmin && (
            <div className="mt-3">
              {!showCarrierForm ? (
                <div className="alert alert-warning py-2 px-3 mb-0 d-flex flex-wrap align-items-center justify-content-between gap-2">
                  <span className="small">
                    <i className="fas fa-user-clock me-1"></i>
                    Bu çıkışın şoför ve plaka bilgisi henüz girilmedi.
                  </span>
                  <button
                    type="button"
                    className="btn btn-sm btn-warning"
                    disabled={anyBusy}
                    onClick={() => {
                      setCarrierForm({
                        driverName: '',
                        driverTcId: '',
                        driverPhone: '',
                        vehiclePlate: '',
                      });
                      setShowCarrierForm(true);
                    }}
                  >
                    <i className="fas fa-truck-fast me-1"></i>
                    Taşıyıcı Bilgisi Gir
                  </button>
                </div>
              ) : (
                <form className="border rounded-3 p-3 bg-light" onSubmit={handleAssignCarrier}>
                  <div className="small text-muted mb-2">
                    <i className="fas fa-circle-info me-1"></i>
                    Bu bilgi mevcut çıkışa işlenir; stok yeniden düşmez.
                  </div>
                  <div className="row g-2">
                    <div className="col-md-6">
                      <label className="form-label small mb-1">Şoför Adı Soyadı</label>
                      <input
                        type="text"
                        className="form-control form-control-sm"
                        value={carrierForm.driverName}
                        onChange={(e) => setCarrierForm((prev) => ({ ...prev, driverName: e.target.value }))}
                      />
                    </div>
                    <div className="col-md-6">
                      <label className="form-label small mb-1">TC Kimlik No</label>
                      <input
                        type="text"
                        inputMode="numeric"
                        maxLength={11}
                        className="form-control form-control-sm"
                        value={carrierForm.driverTcId}
                        onChange={(e) =>
                          setCarrierForm((prev) => ({
                            ...prev,
                            driverTcId: e.target.value.replace(/\D/g, ''),
                          }))
                        }
                      />
                    </div>
                    <div className="col-md-6">
                      <label className="form-label small mb-1">Şoför Telefonu</label>
                      <input
                        type="tel"
                        className="form-control form-control-sm"
                        value={carrierForm.driverPhone}
                        onChange={(e) => setCarrierForm((prev) => ({ ...prev, driverPhone: e.target.value }))}
                      />
                    </div>
                    <div className="col-md-6">
                      <label className="form-label small mb-1">Araç Plakası</label>
                      <input
                        type="text"
                        className="form-control form-control-sm text-uppercase"
                        value={carrierForm.vehiclePlate}
                        onChange={(e) =>
                          setCarrierForm((prev) => ({ ...prev, vehiclePlate: e.target.value }))
                        }
                      />
                    </div>
                  </div>
                  <div className="d-flex gap-2 mt-3">
                    <button type="submit" className="btn btn-sm btn-warning" disabled={anyBusy}>
                      <i className={`fas ${busy === 'carrier' ? 'fa-spinner fa-spin' : 'fa-check'} me-1`}></i>
                      Kaydet
                    </button>
                    <button
                      type="button"
                      className="btn btn-sm btn-light"
                      disabled={anyBusy}
                      onClick={() => setShowCarrierForm(false)}
                    >
                      Vazgeç
                    </button>
                  </div>
                </form>
              )}
            </div>
          )}

          {/* ── Teslim onayı ──
              Planlı teslimat açıkken gizli. Bu düğme kâğıda bilgi işliyor, stoğa
              dokunmuyor; planlı bir sevkiyatta onu kullanmak makbuzu "teslim edildi"
              yapar ama mal rezervede kalırdı. O sevkiyatın doğru düğmesi yukarıdaki
              "Teslimatı Tamamla". */}
          <div className="mt-3" hidden={planOpen || !canConfirmDelivery}>
            {!showConfirmForm ? (
              <button
                type="button"
                className={`btn btn-sm ${receipt.receivedByName ? 'btn-outline-secondary' : 'btn-success'}`}
                disabled={anyBusy}
                onClick={openConfirmForm}
              >
                <i className="fas fa-signature me-1"></i>
                {receipt.receivedByName ? 'Teslim Bilgisini Düzenle' : 'Teslimatı Onayla'}
              </button>
            ) : (
              <form className="border rounded-3 p-3 bg-light" onSubmit={handleConfirm}>
                <div className="row g-2">
                  <div className="col-md-6">
                    <label className="form-label small mb-1">Teslim Eden (Adı Soyadı)</label>
                    <input
                      type="text"
                      className="form-control form-control-sm"
                      value={confirmForm.deliveredByName}
                      onChange={(e) =>
                        setConfirmForm((prev) => ({ ...prev, deliveredByName: e.target.value }))
                      }
                      placeholder="Şoför veya teslim eden personel"
                    />
                  </div>
                  <div className="col-md-6">
                    <label className="form-label small mb-1">
                      Teslim Alan (Adı Soyadı) <span className="text-danger">*</span>
                    </label>
                    <input
                      type="text"
                      className="form-control form-control-sm"
                      value={confirmForm.receivedByName}
                      required
                      onChange={(e) =>
                        setConfirmForm((prev) => ({ ...prev, receivedByName: e.target.value }))
                      }
                      placeholder="Makbuzu imzalayan kişi"
                    />
                  </div>
                  <div className="col-md-6">
                    <label className="form-label small mb-1">Teslim Tarihi</label>
                    <input
                      type="datetime-local"
                      className="form-control form-control-sm"
                      value={confirmForm.deliveredAt}
                      max={toLocalInput(new Date())}
                      onChange={(e) => setConfirmForm((prev) => ({ ...prev, deliveredAt: e.target.value }))}
                    />
                  </div>
                  <div className="col-md-6">
                    <label className="form-label small mb-1">Not</label>
                    <input
                      type="text"
                      className="form-control form-control-sm"
                      value={confirmForm.note}
                      maxLength={500}
                      onChange={(e) => setConfirmForm((prev) => ({ ...prev, note: e.target.value }))}
                      placeholder="İsteğe bağlı"
                    />
                  </div>
                </div>
                <div className="d-flex gap-2 mt-3">
                  <button type="submit" className="btn btn-sm btn-success" disabled={anyBusy}>
                    <i className={`fas ${busy === 'confirm' ? 'fa-spinner fa-spin' : 'fa-check'} me-1`}></i>
                    Kaydet
                  </button>
                  <button
                    type="button"
                    className="btn btn-sm btn-outline-secondary"
                    onClick={() => setShowConfirmForm(false)}
                  >
                    Vazgeç
                  </button>
                </div>
              </form>
            )}
          </div>

          {/* ── Düzenleme geçmişi ──
              Yalnızca içerik en az bir kez düzenlendiyse. Kapalıyken de kimin ve ne zaman
              düzenlediği başlıkta yazıyor; ayrıntı için açmak gerekiyor, varlığını fark
              etmek için değil. */}
          {receipt.editCount > 0 && (
            <div className="mt-3 pt-3 border-top">
              <button
                type="button"
                className="btn btn-link btn-sm p-0 text-decoration-none d-flex align-items-center gap-2 w-100 text-start"
                aria-expanded={showHistory}
                aria-controls={`receipt-history-${receipt.id}`}
                onClick={() => setShowHistory((v) => !v)}
              >
                <i className={`fas ${showHistory ? 'fa-chevron-down' : 'fa-chevron-right'} text-muted`}></i>
                <small className="text-muted text-uppercase">Düzeltme Geçmişi ({receipt.editCount})</small>
                <small className="text-muted ms-auto">
                  Son: {receipt.lastEditedBy || '—'} · {formatDateTime(receipt.lastEditedAt)}
                </small>
              </button>
              {showHistory && (
                <div className="mt-2" id={`receipt-history-${receipt.id}`}>
                  <ReceiptEditHistory transferId={transferId} refreshKey={historyVersion} />
                </div>
              )}
            </div>
          )}

          {/* ── İmzalı nüsha ── */}
          <div className="mt-3 pt-3 border-top">
            <div className="d-flex justify-content-between align-items-center flex-wrap gap-2 mb-2">
              <small className="text-muted text-uppercase">
                İmzalı Nüsha ({receipt.attachments?.length || 0})
              </small>
              <label className={`btn btn-sm btn-outline-primary mb-0 ${anyBusy ? 'disabled' : ''}`}>
                <i
                  className={`fas ${busy === 'upload' ? 'fa-spinner fa-spin' : 'fa-cloud-arrow-up'} me-1`}
                ></i>
                Fotoğraf / PDF Yükle
                <input
                  ref={fileInputRef}
                  type="file"
                  accept="image/jpeg,image/png,image/webp,application/pdf"
                  className="d-none"
                  disabled={anyBusy}
                  onChange={(e) => {
                    const file = e.target.files && e.target.files[0];
                    e.target.value = '';
                    handleUpload(file);
                  }}
                />
              </label>
            </div>

            {!receipt.attachments?.length ? (
              <div className="small text-muted">
                Şoför imzalı nüshayı getirdiğinde buraya yükleyin. Fotoğraf ya da taranmış PDF olabilir.
              </div>
            ) : (
              <div className="d-flex flex-wrap gap-2">
                {receipt.attachments.map((att) => {
                  const isPdf = att.contentType === 'application/pdf';
                  return (
                    <div key={att.id} className="border rounded-3 p-2 text-center" style={{ width: 140 }}>
                      <a
                        href={att.url}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="d-block text-decoration-none"
                        title="Yeni sekmede aç"
                      >
                        {isPdf ? (
                          <div
                            className="d-flex align-items-center justify-content-center bg-light rounded-2"
                            style={{ height: 90 }}
                          >
                            <i className="fas fa-file-pdf fa-2x text-danger"></i>
                          </div>
                        ) : (
                          <img
                            src={att.url}
                            alt="İmzalı nüsha"
                            className="rounded-2"
                            style={{ width: '100%', height: 90, objectFit: 'cover' }}
                          />
                        )}
                      </a>
                      <div className="small text-muted mt-1 text-truncate" title={att.fileName}>
                        {att.fileName || 'nüsha'}
                      </div>
                      <div className="text-muted" style={{ fontSize: '0.7rem' }}>
                        {formatSize(att.sizeBytes)} · {formatDateTime(att.uploadedAt)}
                      </div>
                      {isAdmin && (
                        <button
                          type="button"
                          className="btn btn-link btn-sm text-danger p-0"
                          style={{ fontSize: '0.7rem' }}
                          disabled={anyBusy}
                          onClick={() => handleDeleteAttachment(att.id)}
                        >
                          <i className="fas fa-trash-alt me-1"></i>
                          Sil
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </>
      )}

      {shortages && (
        <ShortageConfirmDialog
          shortages={shortages}
          busy={anyBusy}
          onConfirm={() => completeScheduled(toAcknowledgements(shortages))}
          onClose={() => setShortages(null)}
          returnFocusRef={completeButtonRef}
        />
      )}

      {showContentsEdit && receipt && (
        <HandoverContentsEditModal
          transfer={transfer}
          receipt={receipt}
          onClose={() => setShowContentsEdit(false)}
          onSaved={handleContentsSaved}
        />
      )}
    </div>
  );
}
