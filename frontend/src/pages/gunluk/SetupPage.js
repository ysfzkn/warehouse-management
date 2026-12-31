import React from 'react';
import { useAdminToast } from '../../components/AdminToast';
import EmptyState from '../../components/EmptyState';
import BankModal from '../../components/gunluk/BankModal';
import BranchCard from '../../components/gunluk/BranchCard';
import GrantTable from '../../components/gunluk/GrantTable';
import NamedButton from '../../components/gunluk/NamedButton';
import MoveRegisterModal from '../../components/gunluk/MoveRegisterModal';
import NameListEditor from '../../components/gunluk/NameListEditor';
import NameModal from '../../components/gunluk/NameModal';
import ReceivableModal from '../../components/gunluk/ReceivableModal';
import RegisterModal from '../../components/gunluk/RegisterModal';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { useLedgerWindow } from '../../hooks/useLedgerWindow';
import { useTodayCash } from '../../hooks/useTodayCash';
import { formatIban } from '../../utils/iban';
import { activeFirst } from '../../utils/ledgerItems';

/**
 * Mağazalar ve yetkiler. Yönetici bütün tanımları düzenler; mağazayı yöneten kişi yalnızca kendi
 * mağazalarını görür ve kasa ekler.
 */
export default function SetupPage() {
  const { me, setup, reload } = useLedgerSetup();
  const toast = useAdminToast();
  const { show, element: openWindow } = useLedgerWindow(reload);
  const branches = activeFirst(
    me.admin ? setup.branches : setup.branches.filter(({ level }) => level === 'MANAGE')
  );

  const cash = useTodayCash({
    enabled: branches.some(({ registers }) => registers.some(({ active }) => active)),
  });

  const refresh = async () => {
    if (!(await reload())) toast.warning('Kaydedildi ama liste yenilenemedi. Sayfayı yenileyin.');
  };
  const openName = (kind) => (item) => show(NameModal, { kind, item }, refresh);
  const openBank = (item) => show(BankModal, { item }, refresh);
  const openRegister = (branch) => (register) => show(RegisterModal, { branch, register }, refresh);
  const openMove = (branch) => (register) =>
    show(
      MoveRegisterModal,
      { branch, register, balance: cash.failed ? null : cash.balanceOf(register.id) },
      refresh
    );
  const canMoveFrom = (branch) => me.admin && branches.some(({ id, active }) => active && id !== branch.id);
  // Devreden alacak bu sayfada listelenmez; kayıttan sonra yenilenecek bir şey yoktur.
  const openReceivable = (bank) => show(ReceivableModal, { bankId: bank.id }, () => {});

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
            <i className="fas fa-plus me-2" aria-hidden="true" />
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
            onMoveRegister={canMoveFrom(branch) ? openMove(branch) : undefined}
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
              onAdd={() => openBank()}
              onEdit={openBank}
              detailOf={({ iban }) => iban && formatIban(iban)}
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
      {openWindow}
    </>
  );
}
