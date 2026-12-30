import React, { useState } from 'react';
import { useLedgerSave } from '../../hooks/useLedgerSave';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useRequestId } from '../../hooks/useRequestId';
import { formatDayTr, formatIsoDateTr } from '../../utils/date';
import { amountText, parseAmount, settlementPreview } from '../../utils/ledgerAmount';
import { ledgerApi } from '../../utils/ledgerApi';
import { commissionText, countText, expectedPayout, sumAmounts } from '../../utils/ledgerSettlements';
import { formatTRY } from '../../utils/money';
import { useAdminToast } from '../AdminToast';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

const MAY_BE_SAVED =
  'Ödemenin işlenip işlenmediği öğrenilemedi. İşlenmiş olabilir; bu pencerede yeniden “Kaydet”e ' +
  'basmanız güvenlidir, ikinci ödeme oluşmaz.';

const CHECK_PAYOUTS = 'Ödeme işlenmiş olabilir. Yeniden işlemeden önce bankanın yatan ödemelerine bakın.';

const idsText = (ids) => [...ids].sort((a, b) => a - b).join();

const sameSales = (before, now) =>
  before.length === now.length &&
  now.every((sale) =>
    before.some(({ id, amount, date }) => id === sale.id && amount === sale.amount && date === sale.date)
  );

/** Sunucu aynı requestId için ilk ödemeyi döndürür; gönderilenle aynı mı? Geri alınmış ödemenin satışı
 * yoktur, aynı çıkmaz. */
const isSamePayout = ({ entry, sales }, sent) =>
  entry.date === sent.date &&
  entry.amount === sent.netAmount &&
  entry.refundDeducted === sent.refundDeducted &&
  idsText(sales.map(({ id }) => id)) === idsText(sent.entryIds);

/** Hesaba geçenin önerisi: girilmiş kesintiler ve düşülen iade çıkınca kalan. Kesinti hiç yoksa boş. */
const suggestedNet = (sales, refund) => {
  const payout = expectedPayout(sales);
  return payout ? amountText(Math.max(sumAmounts([payout.net, -(refund ?? 0)]), 0)) : '';
};

const read = (form, sales, today) => {
  const gross = sumAmounts(sales.map(({ amount }) => amount));
  const refund = form.refund.trim() ? parseAmount(form.refund) : 0;
  const netText = form.net ?? suggestedNet(sales, refund);
  const net = parseAmount(netText);
  const preview = settlementPreview(gross, net, refund);
  const exceeds = net !== null && refund !== null && !preview;
  const newest = sales
    .map(({ date }) => date)
    .sort()
    .at(-1);

  const tooMuch =
    refund > 0
      ? 'Yatan tutar ile iadenin toplamı seçilen kayıtlardan fazla. Eksik kayıt varsa ekleyin ya da iadenin ' +
        'kalanını sonraki ödemeye yazın.'
      : 'Yatan tutar seçilen kayıtlardan fazla. Eksik kayıt seçmiş olabilirsiniz.';
  const dateProblem = () => {
    if (!form.date || form.date > today) return 'Bugünü ya da geçmiş bir günü seçin.';
    return form.date < newest
      ? `Seçtiğiniz en yeni kayıt ${formatIsoDateTr(newest)} tarihli. O günü ya da sonrasını seçin.`
      : '';
  };
  return {
    gross,
    netText,
    net,
    refund,
    preview,
    excess: exceeds ? sumAmounts([net, refund, -gross]) : 0,
    newest,
    problems: {
      net:
        (net === null && 'Hesaba geçen tutarı yazın, örneğin 1.250,50. Para geçmediyse 0 yazın.') ||
        (exceeds && tooMuch) ||
        '',
      date: dateProblem(),
      refund: refund === null ? 'İadeyi sayı olarak yazın, örneğin 250,00. İade yoksa boş bırakın.' : '',
    },
  };
};

const resultOf = ({ net, preview, excess }) => {
  if (excess) return `Seçilen toplamdan ${formatTRY(excess)} fazla.`;
  if (net === null) return 'Banka hareketinde görünen tutarı yazın.';
  if (!preview) return 'Düşülen iadeyi tamamlayın, banka kesintisi burada görünür.';
  return preview.commission > 0
    ? `Banka kesintisi ${commissionText(preview)}, gidere yazılır.`
    : 'Banka kesintisi yok.';
};

const estimateHint = ({ missing }) =>
  'Tahmini tutar, girilmiş kesintilerle hesaplandı. Banka hareketinde görünen tutarla karşılaştırın, ' +
  `farklıysa düzeltin.${missing ? ` ${missing} kaydın kesintisi girilmediği için tutarı tam sayıldı.` : ''}`;

function FirstAttempt({ payout: { entry, gross } }) {
  return (
    <div className="gunluk-note" role="alert">
      {entry.cancelledAt ? (
        <p>
          İlk denemeniz kaydedilmiş, sonra geri alınmış. Kayıtlar yeniden bekliyor. Bu pencereyi kapatıp
          kayıtları yeniden seçin.
        </p>
      ) : (
        <p>
          Kaydedilen ödeme: {formatIsoDateTr(entry.date)}, kart tutarı {formatTRY(gross)}, düşülen iade{' '}
          {formatTRY(entry.refundDeducted)}, hesaba geçen {formatTRY(entry.amount)}. Son yazdıklarınız
          kaydedilmedi. Değiştirmek için yatan ödemelerden bu ödemeyi açıp geri alın, sonra yeniden işleyin.
        </p>
      )}
    </div>
  );
}

/**
 * Bankanın toplu ödemesini işleme. sales: sayfada seçilen bekleyen satışlar, date: açılıştaki gün.
 * Kesinti burada yalnızca önizlenir; kaydedilen rakamı sunucu hesaplar. Sunucu reddederse bekleyenler
 * yeniden okunur: artık beklemeyen satış düşer, yeni toplam gösterilir ve yeniden onay beklenir.
 */
export default function SettlementModal({ bank, sales: selected, date, onSaved, onClose, onReload }) {
  const { me } = useLedgerSetup();
  const toast = useAdminToast();
  const requestId = useRequestId();
  const { busy, error, setError, save, close, mayBeSaved } = useLedgerSave({ onClose, onReload });
  const [sales, setSales] = useState(selected);
  // net null: kişi yazmadı, öneri seçilenlerle ve iadeyle birlikte değişir.
  const [form, setForm] = useState({ net: null, date, refund: '' });
  const [tried, setTried] = useState(false);
  const [firstAttempt, setFirstAttempt] = useState(null);

  const change = (field) => (value) => setForm((old) => ({ ...old, [field]: value }));
  const values = read(form, sales, me.today);
  const { gross, net, refund, problems } = values;
  const payout = form.net === null ? expectedPayout(sales) : null;

  const recheckSales = async (errorCode) => {
    let banks;
    try {
      [banks] = await Promise.all([ledgerApi.pending(), onReload()]);
    } catch {
      return; // Sunucunun söylediği ve yazılanlar pencerede kalır.
    }
    const waiting = banks.find(({ bankId }) => bankId === bank.id)?.entries ?? [];
    const fresh = waiting.filter(({ id }) => sales.some((sale) => sale.id === id));
    if (!fresh.length) {
      // Yanıtı kaybolan ilk deneme işlenmişse satışlar o yüzden beklemiyordur.
      toast.warning(
        mayBeSaved() ? CHECK_PAYOUTS : 'Seçtiğiniz kayıtlar artık bu bankada beklemiyor. Ödeme işlenmedi.'
      );
      onClose();
      return;
    }
    if (sameSales(sales, fresh)) {
      if (errorCode === 'RESOURCE_001' && mayBeSaved()) {
        setError(
          'İlk denemeniz kaydedilip geri alınmış olabilir. Pencereyi kapatıp kayıtları yeniden seçin.'
        );
      }
      return;
    }
    const gone = sales.length - fresh.length;
    setSales(fresh);
    setError(
      `Seçtiğiniz kayıtlar siz bakarken değişti. ${gone ? `${gone} kayıt artık beklemiyor. ` : ''}` +
        `Yeni toplam ${formatTRY(sumAmounts(fresh.map(({ amount }) => amount)))}. Kontrol edip yeniden kaydedin.`
    );
  };

  const submit = async () => {
    setTried(true);
    if (Object.values(problems).some(Boolean)) return;
    const sent = {
      bankId: bank.id,
      date: form.date,
      netAmount: net,
      refundDeducted: refund,
      expectedGross: gross,
      entryIds: sales.map(({ id }) => id),
    };
    const saved = await save(() => ledgerApi.settle({ requestId, ...sent }), {
      unansweredMessage: MAY_BE_SAVED,
      recheck: recheckSales,
    });
    if (!saved) return;
    if (mayBeSaved() && !isSamePayout(saved, sent)) {
      setFirstAttempt(saved);
      return;
    }
    const day = saved.entry.date === me.today ? '' : ` ${formatDayTr(saved.entry.date)} gününe yazıldı.`;
    toast.success(`Ödeme işlendi, kayıtlar “Yattı” oldu.${day}`);
    onSaved();
  };

  /** Yeniden açılan pencere yeni requestId alır; uyarılmayan kişi aynı ödemeyi yeniden işlemeye kalkar. */
  const closeWindow = () => {
    if (mayBeSaved()) toast.warning(CHECK_PAYOUTS);
    close();
  };

  if (firstAttempt) {
    return (
      <LedgerModal title="İlk denemeniz kaydedilmiş" onClose={onSaved}>
        <FirstAttempt payout={firstAttempt} />
      </LedgerModal>
    );
  }
  return (
    <LedgerModal
      title={`${bank.name} ödemesi`}
      onClose={closeWindow}
      onSubmit={submit}
      busy={busy}
      error={error}
    >
      <p>
        {countText(sales)}, toplam <b className="gunluk-num">{formatTRY(gross)}</b>
      </p>
      <LedgerField
        label="Hesaba geçen tutar (₺)"
        value={values.netText}
        onChange={change('net')}
        inputMode="decimal"
        placeholder="0,00"
        autoComplete="off"
        className="gunluk-big gunluk-num"
        hint={payout ? estimateHint(payout) : undefined}
        problem={problems.net}
        showProblem={tried || values.excess > 0}
      />
      <LedgerField
        label="Yattığı gün"
        type="date"
        min={values.newest}
        max={me.today}
        value={form.date}
        onChange={change('date')}
        problem={problems.date}
        showProblem={tried}
      />
      <LedgerField
        label="Düşülen iade (₺, isteğe bağlı)"
        value={form.refund}
        onChange={change('refund')}
        inputMode="decimal"
        placeholder="0,00"
        autoComplete="off"
        className="gunluk-num"
        hint="Banka bir müşterinin iadesini bu ödemeden kestiyse yazın."
        problem={problems.refund}
        showProblem={tried}
      />
      <div className="gunluk-note" role="status">
        <p>{resultOf(values)}</p>
        {refund > 0 && (
          <p>İade burada gidere yazılmaz; henüz girmediyseniz “Müşteri iadesi” gideri olarak ekleyin.</p>
        )}
      </div>
    </LedgerModal>
  );
}
