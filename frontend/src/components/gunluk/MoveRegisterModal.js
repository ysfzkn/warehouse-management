import React, { useState } from 'react';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { freshlyLoaded, useLedgerSave } from '../../hooks/useLedgerSave';
import { ledgerApi } from '../../utils/ledgerApi';
import { formatTRY } from '../../utils/money';
import { useAdminToast } from '../AdminToast';
import ChoiceField from './ChoiceField';
import LedgerField from './LedgerField';
import LedgerModal from './LedgerModal';

const STAY = 'STAY';
const FOLLOW = 'FOLLOW';
const HISTORIES = [
  { id: STAY, name: 'Eski mağazada kalsın' },
  { id: FOLLOW, name: 'Yeni mağazaya geçsin' },
];

const sameName = (one, other) =>
  one.trim().toLocaleLowerCase('tr-TR') === other.trim().toLocaleLowerCase('tr-TR');

/** Seçilen yolun neyi değiştirdiği; iki yolun farkı geri dönülmesi zor olduğu için açıkça yazılır. */
function Outcome({ history, cash }) {
  const lines =
    history === STAY
      ? [
          `Yeni mağazada bugünün tarihiyle bir kasa açılır, ${cash} oraya aktarılır.`,
          'Eski mağazadaki kasa pasife alınır. Eski kayıtları ve toplamları orada kalır.',
        ]
      : [
          `Kasa, ${cash}, nakit kayıtları, taksitli satışları ve gün kapanışlarıyla yeni mağazaya geçer.`,
          'İki mağazanın geçmiş günlerdeki toplamları değişir.',
          'Kart ve havale kayıtları kasaya değil mağazaya yazıldığı için eski mağazada kalır.',
        ];
  return (
    <ul className="gunluk-note gunluk-note-list">
      {lines.map((line) => (
        <li key={line}>{line}</li>
      ))}
    </ul>
  );
}

/**
 * Kasayı başka mağazaya taşır (yalnızca yönetici). Eski kayıtların nerede kalacağı her seferinde
 * sorulur, hazır seçili gelmez. balance: kasadaki bugünkü nakit, bilinmiyorsa boş.
 */
export default function MoveRegisterModal({ branch, register, balance, onSaved, onClose }) {
  const { setup, reload } = useLedgerSetup();
  const toast = useAdminToast();
  const { busy, error, setError, save, close } = useLedgerSave({ onClose, onReload: reload });
  const [current, setCurrent] = useState(register);
  const targets = setup.branches.filter(({ id, active }) => active && id !== branch.id);
  const [targetId, setTargetId] = useState(targets.length === 1 ? String(targets[0].id) : '');
  const [name, setName] = useState(register.name);
  const [history, setHistory] = useState('');
  const [tried, setTried] = useState(false);

  const target = targets.find(({ id }) => String(id) === targetId);
  const taken = target?.registers.find((other) => sameName(other.name, name));
  const problems = {
    target: target ? '' : 'Kasanın gideceği mağazayı seçin.',
    name:
      (!name.trim() && 'Bir ad yazın.') ||
      (taken &&
        `Yeni mağazada bu adda ${taken.active ? 'bir' : 'pasif bir'} kasa var. Başka bir ad yazın.`) ||
      '',
    history: history ? '' : 'Eski kayıtların nerede görüneceğini seçin.',
  };

  const loadFresh = async () => {
    const fresh = await reload();
    const latest = fresh?.setup.branches
      .find(({ id }) => id === branch.id)
      ?.registers.find(({ id, active }) => id === register.id && active);
    if (!latest) return;
    setCurrent(latest);
    setError(freshlyLoaded(', kontrol edip yeniden taşıyın.'));
  };
  const submit = async () => {
    setTried(true);
    if (problems.target || problems.name || problems.history) return;
    const body = {
      branchId: target.id,
      name: name.trim(),
      keepHistory: history === STAY,
      version: current.version,
    };
    const moved = await save(() => ledgerApi.moveRegister(current.id, body), {
      onStale: loadFresh,
      unansweredMessage:
        'Yanıt alınamadı, kasa taşınmış olabilir. Pencereyi kapatıp mağazaların kasalarına bakın.',
    });
    if (!moved) return;
    toast.success(`${body.name} artık ${target.name} mağazasında.`);
    onSaved();
  };

  return (
    <LedgerModal
      title={`${current.name}, başka mağazaya taşı`}
      onClose={close}
      onSubmit={submit}
      submitLabel="Kasayı taşı"
      busy={busy}
      error={error}
    >
      <p className="gunluk-muted">
        Şimdiki mağazası {branch.name}
        {typeof balance === 'number' && (
          <>
            , içinde <b className="gunluk-num">{formatTRY(balance)}</b> var
          </>
        )}
        . Yalnızca para göndermek için Bugün ekranındaki “Aktar”ı kullanın.
      </p>
      <LedgerField
        label="Hangi mağazaya"
        as="select"
        value={targetId}
        onChange={setTargetId}
        problem={problems.target}
        showProblem={tried}
      >
        <option value="">Seçin</option>
        {targets.map(({ id, name: branchName }) => (
          <option key={id} value={id}>
            {branchName}
          </option>
        ))}
      </LedgerField>
      <LedgerField
        label="Yeni mağazadaki adı"
        value={name}
        onChange={setName}
        maxLength={100}
        autoComplete="off"
        problem={problems.name}
        showProblem={tried || !!taken}
      />
      <ChoiceField
        label="Eski kayıtlar"
        options={HISTORIES}
        value={history}
        onChange={setHistory}
        problem={problems.history}
        showProblem={tried}
        columns={2}
      />
      {history && (
        <Outcome
          history={history}
          cash={typeof balance === 'number' ? `içindeki ${formatTRY(balance)}` : 'içindeki para'}
        />
      )}
    </LedgerModal>
  );
}
