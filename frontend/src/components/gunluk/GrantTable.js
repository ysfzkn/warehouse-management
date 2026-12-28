import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { errorMessage, isUnanswered, ledgerApi } from '../../utils/ledgerApi';
import { itemName } from '../../utils/ledgerItems';
import { useAdminToast } from '../AdminToast';
import ErrorState from '../ErrorState';

const LEVELS = [
  ['', 'Erişim yok', 'mağazayı hiçbir listede ve toplamda görmez'],
  ['VIEW', 'Görür', 'kayıtlara bakar'],
  ['RECORD', 'Kayıt girer', 'satış ve gider ekler, kendi kaydını o gün düzeltir'],
  ['MANAGE', 'Yönetir', 'her kaydı düzeltir, günü kapatır, kasa ekler'],
];

const cellKey = (userId, branchId) => `${userId}:${branchId}`;

/**
 * Kişi × mağaza yetkileri. Her hücre kendi başına kaydedilir. Aynı hücrede yeni seçim, süren
 * isteğin bitmesini bekler: istekler sunucuda sıra değiştirip eski seçimi geçerli bırakmasın diye.
 */
export default function GrantTable({ branches }) {
  const toast = useAdminToast();
  // Sunucunun onayladığı yetkiler.
  const [people, setPeople] = useState(null);
  const [loadError, setLoadError] = useState(null);
  // Hücre başına, kaydedilmekte olan seçim ({ level }) ya da son kaydın hatası ({ error }).
  const [cells, setCells] = useState({});
  const choices = useRef(new Map());
  const onScreen = useRef(false);
  useEffect(() => {
    onScreen.current = true;
    return () => {
      onScreen.current = false;
    };
  }, []);

  const load = useCallback(async () => {
    setLoadError(null);
    try {
      setPeople(await ledgerApi.grants());
    } catch (err) {
      setLoadError(errorMessage(err));
    }
  }, []);
  useEffect(() => {
    load();
  }, [load]);

  /** Yalnızca bu hücre alınır; yanıt, öbür hücrelerin süren kayıtlarından eski olabilir. */
  const confirm = (grant, branchId) =>
    setPeople((old) =>
      old.map((person) =>
        person.userId === grant.userId
          ? { ...person, levels: { ...person.levels, [branchId]: grant.levels[branchId] } }
          : person
      )
    );

  const saveUntilSettled = async ({ userId, username }, branch) => {
    const branchId = branch.id;
    const key = cellKey(userId, branchId);
    const isLast = (choice) => choices.current.get(key) === choice;
    let choice;
    do {
      choice = choices.current.get(key);
      let failure = null;
      try {
        const { level } = choice;
        confirm(await ledgerApi.saveGrant({ userId, branchId, level: level || null }), branchId);
      } catch (err) {
        failure = err;
      }
      if (failure && isUnanswered(failure)) {
        // Yetki değişmiş olabilir; tablo tahmini değil, sunucudakini göstermeli.
        const fresh = await ledgerApi.grants().catch(() => []);
        const person = fresh.find((grant) => grant.userId === userId);
        if (person) confirm(person, branchId);
        if (person && (person.levels[branchId] ?? '') === choice.level) failure = null;
      }
      if (isLast(choice)) {
        const settled = failure && { error: errorMessage(failure) };
        setCells((old) => ({ ...old, [key]: settled }));
        if (!failure) toast.success('Yetki güncellendi.');
        else if (!onScreen.current) {
          // Hücre artık görünmüyor; erişimin değişmediği yine de bilinmeli.
          toast.error(`${username}, ${itemName(branch)}: yetki kaydedilemedi. ${settled.error}`);
        }
      }
    } while (!isLast(choice));
    choices.current.delete(key);
  };

  const choose = (person, branch, level) => {
    const key = cellKey(person.userId, branch.id);
    const saving = choices.current.has(key);
    choices.current.set(key, { level });
    setCells((old) => ({ ...old, [key]: { level } }));
    if (!saving) saveUntilSettled(person, branch);
  };

  const cellOf = (person, branch) => {
    const { userId, username, levels } = person;
    const key = cellKey(userId, branch.id);
    const { level, error } = cells[key] ?? {};
    const id = `yetki-${userId}-${branch.id}`;
    return (
      <td key={branch.id}>
        <label className="visually-hidden" htmlFor={id}>
          {username}, {itemName(branch)}
        </label>
        <select
          id={id}
          className="form-select"
          value={level ?? levels[branch.id] ?? ''}
          onChange={(event) => choose(person, branch, event.target.value)}
          aria-busy={level !== undefined}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-hata` : undefined}
        >
          {LEVELS.map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </select>
        {error && (
          <p id={`${id}-hata`} className="gunluk-error" role="alert">
            {error}
          </p>
        )}
      </td>
    );
  };

  const table = () => {
    if (loadError) return <ErrorState compact description={loadError} onRetry={load} />;
    if (!people) {
      return (
        <div role="status">
          <span className="visually-hidden">Yükleniyor…</span>
          <div className="skeleton gunluk-skeleton" />
        </div>
      );
    }
    if (!people.length) {
      return (
        <p className="gunluk-empty">
          Yetki verilecek kişi yok. Önce <Link to="/admin-settings">Ayarlar</Link> ekranından kullanıcı
          ekleyin.
        </p>
      );
    }
    return (
      <div className="gunluk-scroll gunluk-grants">
        <table>
          <thead>
            <tr>
              <th scope="col">Kişi</th>
              {branches.map((branch) => (
                <th key={branch.id} scope="col">
                  {itemName(branch)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {people.map((person) => (
              <tr key={person.userId}>
                <th scope="row">{person.username}</th>
                {branches.map((branch) => cellOf(person, branch))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    );
  };

  return (
    <section className="gunluk-card" aria-labelledby="yetki-baslik">
      <h2 id="yetki-baslik">Kim neyi yapabilir</h2>
      <p className="gunluk-muted">
        Yönetici her mağazada yetkilidir, bu tabloda yer almaz. Diğer kişilere mağaza mağaza yetki verilir.
      </p>
      {table()}
      <ul className="gunluk-keys">
        {LEVELS.map(([value, label, meaning]) => (
          <li key={value}>
            <b>{label}:</b> {meaning}
          </li>
        ))}
      </ul>
    </section>
  );
}
