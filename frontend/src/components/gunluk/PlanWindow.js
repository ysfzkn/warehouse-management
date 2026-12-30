import React, { useRef } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { usePlansDetail } from '../../hooks/usePlansDetail';
import { useRefocus } from '../../hooks/useRefocus';
import { useServerDay } from '../../hooks/useServerDay';
import '../../pages/gunluk/gunluk-taksit.css';
import { formatIsoDateTr } from '../../utils/date';
import { placeText } from '../../utils/ledgerEntryTexts';
import { dueText, planTitle, reminderUrl } from '../../utils/ledgerPlans';
import { sumAmounts } from '../../utils/ledgerSettlements';
import { IN_TONE, SALE_TONE } from '../../utils/ledgerTones';
import { formatTRY } from '../../utils/money';
import CollectionModal from './CollectionModal';
import LedgerModal from './LedgerModal';
import OpenButton from './OpenButton';
import PlanProgress from './PlanProgress';
import ReadResults from './ReadResults';
import RescheduleModal from './RescheduleModal';

const COLLECT = 'INSTALMENT_COLLECTION';

const STATES = {
  PAID: ['Ödendi', 'gunluk-tag-done'],
  PARTIAL: ['Bir kısmı ödendi', ''],
  OVERDUE: ['Gecikti', 'gunluk-tag-wait'],
  WAITING: ['Bekliyor', ''],
};

function Figure({ label, children }) {
  return (
    <li>
      <span>{label}</span> <b className="gunluk-num">{children}</b>
    </li>
  );
}

function Summary({ row, today, headRef }) {
  const due = dueText(row, today);
  return (
    <div ref={headRef} tabIndex={-1} className="taksit-head">
      <p>
        {planTitle(row)}
        <span className="gunluk-muted gunluk-under">
          {[row.branchName, formatIsoDateTr(row.date), row.customerPhone].filter(Boolean).join(' · ')}
        </span>
      </p>
      <PlanProgress plan={row} />
      <ul className="gunluk-lines">
        <Figure label={row.type === 'SALE' ? 'Satış tutarı' : 'Devreden alacak'}>
          <span className={row.type === 'SALE' ? SALE_TONE : undefined}>{formatTRY(row.total)}</span>
        </Figure>
        <Figure label="Ödenen">
          <span className={IN_TONE}>{formatTRY(row.collected)}</span>
        </Figure>
        <Figure label="Kalan">{formatTRY(row.remaining)}</Figure>
      </ul>
      {due && <span className="gunluk-tag gunluk-tag-wait">{due}</span>}
    </div>
  );
}

function Schedule({ instalments }) {
  return (
    <section>
      <h3 className="taksit-title">Taksitler</h3>
      <ol className="gunluk-lines taksit-schedule" aria-label="Taksitler">
        {instalments.map(({ seq, dueDate, amount, paid, state }) => {
          const [text, tone] = STATES[state];
          return (
            <li key={seq}>
              <span>
                {seq === 0 ? 'Peşinat' : `${seq}. taksit`}{' '}
                <span className="gunluk-muted gunluk-num">{formatIsoDateTr(dueDate)}</span>
              </span>{' '}
              <span className={`gunluk-tag ${tone}`.trim()}>{text}</span>{' '}
              <b className="gunluk-num">{formatTRY(amount)}</b>
              {paid > 0 && state !== 'PAID' && (
                <span className="gunluk-muted gunluk-line-below">
                  {formatTRY(paid)} ödendi, {formatTRY(sumAmounts([amount, -paid]))} kaldı
                </span>
              )}
            </li>
          );
        })}
      </ol>
    </section>
  );
}

function Collections({ collections, collected, disabled, onOpen }) {
  const hidden = sumAmounts([collected, ...collections.map(({ amount }) => -amount)]);
  return (
    <section>
      <h3 className="taksit-title">Tahsilatlar</h3>
      {collections.length > 0 && (
        <ul className="gunluk-rows-flush" aria-label="Tahsilatlar">
          {collections.map((entry) => (
            <li key={entry.id}>
              <button
                type="button"
                className="gunluk-row taksit-collection"
                disabled={disabled}
                onClick={() => onOpen(entry)}
              >
                <span className="gunluk-num">{formatIsoDateTr(entry.date)}</span>{' '}
                <span>
                  {placeText(entry)}{' '}
                  {entry.description && (
                    <span className="gunluk-muted gunluk-under">{entry.description}</span>
                  )}
                </span>{' '}
                <b className={`gunluk-num ${IN_TONE}`}>{formatTRY(entry.amount)}</b>
              </button>
            </li>
          ))}
        </ul>
      )}
      {hidden > 0 && (
        <p className="gunluk-muted">{formatTRY(hidden)}, görme yetkiniz olmayan bir mağazada alındı.</p>
      )}
      {!collections.length && !(hidden > 0) && <p className="gunluk-muted">Henüz tahsilat yok.</p>}
    </section>
  );
}

function Contents({ plan, headRef, opening, onCollect, onReschedule, onOpenEntry }) {
  const { today } = useLedgerSetup().me;
  const { entry, row, instalments, collections, collectable, reschedulable } = plan;
  const reminder = reminderUrl(row);
  return (
    <div className="gunluk-stack">
      <Summary row={row} today={today} headRef={headRef} />
      <div className="gunluk-bar">
        {collectable && (
          <OpenButton type={COLLECT} className="btn-primary" opening={opening} onOpen={onCollect}>
            Tahsil et
          </OpenButton>
        )}
        {reschedulable && (
          <button
            type="button"
            className="btn btn-outline-secondary"
            disabled={!!opening}
            onClick={onReschedule}
          >
            Vadeleri değiştir
          </button>
        )}
        {reminder && (
          <a className="btn btn-outline-secondary" href={reminder} target="_blank" rel="noopener noreferrer">
            <i className="fab fa-whatsapp me-2" aria-hidden="true" />
            WhatsApp’tan hatırlat
            <span className="visually-hidden"> (yeni sekmede açılır)</span>
          </a>
        )}
      </div>
      {reminder && <p className="gunluk-muted">Mesaj hazır gelir, siz gönderirsiniz.</p>}
      <Schedule instalments={instalments} />
      <Collections
        collections={collections}
        collected={row.collected}
        disabled={!!opening}
        onOpen={onOpenEntry}
      />
      <div>
        <button
          type="button"
          className="btn btn-link gunluk-row-btn taksit-entry"
          disabled={!!opening}
          onClick={() => onOpenEntry(entry)}
        >
          {row.type === 'SALE' ? 'Satış kaydını aç' : 'Devreden taksit kaydını aç'}
        </button>
      </div>
    </div>
  );
}

/**
 * Bir taksit planının içi: taksitler, tahsilatlar ve yapılabilecekler. Yetkiyi sunucunun collectable
 * ve reschedulable alanları söyler. Alt pencereler bunun üstünde açılır, kapanınca buraya dönülür;
 * kayıttan sonra hem plan hem arkadaki sayfa (onReload) yenilenir.
 */
export default function PlanWindow({ planId, closedDay, onClose, onReload }) {
  const read = usePlansDetail(planId);
  const head = useRef(null);
  const refocus = useRefocus(() => head.current);
  const reload = async () => {
    await Promise.all([read.reload(), onReload()]);
    refocus();
  };
  const { today } = useLedgerSetup().me;
  const { show, openEntry, isOpen, element } = useLedgerWindow(reload, { closedDay, shownDate: today });
  const { opening, askDay } = useServerDay({ pageKey: planId, isOpen });
  const plan = read.data?.plan;

  const collect = () =>
    askDay(COLLECT, (fresh) =>
      show(CollectionModal, { type: COLLECT, plan: plan.row, date: fresh.me.today })
    );
  return (
    <>
      <LedgerModal title={plan?.row.customerName ?? 'Taksit planı'} onClose={onClose}>
        <ReadResults read={read} problemTitle="Taksit planı yüklenemedi">
          {() =>
            plan ? (
              <Contents
                plan={plan}
                headRef={head}
                opening={opening}
                onCollect={collect}
                onReschedule={() => show(RescheduleModal, { plan })}
                onOpenEntry={openEntry}
              />
            ) : (
              <p className="gunluk-note">Bu plan iptal edilmiş ya da artık görme yetkiniz yok.</p>
            )
          }
        </ReadResults>
      </LedgerModal>
      {element}
    </>
  );
}
