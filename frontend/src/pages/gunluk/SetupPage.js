import React, { useRef, useState } from 'react';
import { useAdminToast } from '../../components/AdminToast';
import EmptyState from '../../components/EmptyState';
import BranchCard from '../../components/gunluk/BranchCard';
import GrantTable from '../../components/gunluk/GrantTable';
import NamedButton from '../../components/gunluk/NamedButton';
import NameListEditor from '../../components/gunluk/NameListEditor';
import NameModal from '../../components/gunluk/NameModal';
import ReceivableModal from '../../components/gunluk/ReceivableModal';
import RegisterModal from '../../components/gunluk/RegisterModal';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useTodayCash } from '../../hooks/useTodayCash';
import { activeFirst } from '../../utils/ledgerItems';

/**
 * Mağazalar ve yetkiler. Yönetici bütün tanımları düzenler; mağazayı yöneten kişi yalnızca kendi
 * mağazalarını görür ve kasa ekler.
 */
export default function SetupPage() {
  const { me, setup, reload } = useLedgerSetup();
  const toast = useAdminToast();
  // Açık pencere: { Modal, props, key }
  const [open, setOpen] = useState(null);
  const opened = useRef(0);
  const branches = activeFirst(
    me.admin ? setup.branches : setup.branches.filter(({ level }) => level === 'MANAGE')
  );

  const cash = useTodayCash({
    enabled: branches.some(({ registers }) => registers.some(({ active }) => active)),
  });

  // Her açılış yeni pencere: arkadan açılan bir başkası öncekinin yazılarını devralmasın.
  const show = (Modal, props) => {
    opened.current += 1;
    setOpen({ Modal, props, key: opened.current });
  };
  const close = () => setOpen(null);
  const saved = async () => {
    close();
    if (!(await reload())) toast.warning('Kaydedildi ama liste yenilenemedi. Sayfayı yenileyin.');
  };
  const openName = (kind) => (item) => show(NameModal, { kind, item, onSaved: saved });
  const openRegister = (branch) => (register) => show(RegisterModal, { branch, register, onSaved: saved });
  // Devreden alacak bu sayfada listelenmez; kayıttan sonra yenilenecek bir şey yoktur.
  const openReceivable = (bank) =>
    show(ReceivableModal, { bankId: bank.id, onSaved: close, onReload: reload });

  const firstSetup = (
    <>
      <h1>Mağazalar ve yetkiler</h1>
      <div className="gunluk-card">
        <EmptyState
          icon="fas fa-store"
          title="Önce mağazanızı ekleyin"
          description="Satış ve gider girmek için bir mağaza ve o mağazada bir kasa gerekir."
          actionLabel="Mağaza ekle"
          onAction={() => openName('branch')()}
        />
      </div>
    </>
  );
  const definitions = (
    <>
      <div className="gunluk-bar">
        <h1 className="gunluk-grow">Mağazalar ve yetkiler</h1>
        {me.admin && (
          <button type="button" className="btn btn-primary" onClick={() => openName('branch')()}>
            Mağaza ekle
          </button>
        )}
      </div>
      {cash.failed && (
        <div className="gunluk-bar gunluk-muted" role="status">
          Kasalardaki bugünkü nakit alınamadı.
          <button type="button" className="btn btn-outline-secondary" onClick={cash.retry}>
            Yeniden dene
          </button>
        </div>
      )}
      <div className="gunluk-two">
        {branches.map((branch) => (
          <BranchCard
            key={branch.id}
            branch={branch}
            cash={cash}
            onAddRegister={() => openRegister(branch)()}
            onEdit={me.admin ? () => openName('branch')(branch) : undefined}
            onEditRegister={me.admin ? openRegister(branch) : undefined}
          />
        ))}
      </div>
      {me.admin && (
        <>
          <GrantTable branches={branches} />
          <div className="gunluk-two">
            <NameListEditor
              title="Bankalar"
              items={setup.banks}
              emptyText="Henüz banka yok. Kartla ya da havaleyle satış girmek için bir banka ekleyin."
              addLabel="Banka ekle"
              onAdd={() => openName('bank')()}
              onEdit={openName('bank')}
              extraAction={(bank) =>
                bank.active && (
                  <NamedButton
                    action="Devreden alacak ekle"
                    name={bank.name}
                    onClick={() => openReceivable(bank)}
                  />
                )
              }
            />
            <NameListEditor
              title="Gider türleri"
              items={setup.categories}
              emptyText="Henüz gider türü yok. Gider girmek için bir tür ekleyin."
              addLabel="Gider türü ekle"
              onAdd={() => openName('category')()}
              onEdit={openName('category')}
            />
          </div>
        </>
      )}
    </>
  );
  // Pencere tek yerde çizilir: ilk mağaza arkada gelip ekranı değiştirince sökülmesin.
  return (
    <>
      {me.admin && !branches.length ? firstSetup : definitions}
      {open && <open.Modal key={open.key} {...open.props} onClose={close} />}
    </>
  );
}
