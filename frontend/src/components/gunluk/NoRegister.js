import React from 'react';
import { useNavigate } from 'react-router-dom';
import { useLedgerSetup } from '../../hooks/useLedgerSetup';
import { managesAny } from '../../utils/ledgerRegisters';
import EmptyState from '../EmptyState';

/** Hiç kasa yokken kayıt girilen sayfaların yerine görünür. title: sayfanın başlığı. */
export default function NoRegister({ title }) {
  const { me } = useLedgerSetup();
  const navigate = useNavigate();
  const canSetUp = managesAny(me);
  return (
    <>
      <h1>{title}</h1>
      <div className="gunluk-card">
        <EmptyState
          icon="fas fa-cash-register"
          title="Henüz kasa yok"
          description={
            canSetUp
              ? 'Kayıt girmek için bir mağaza ve o mağazada bir kasa gerekir. Önce onları ekleyin.'
              : 'Kayıt girmek için bir kasa gerekir. Yöneticinizden eklemesini isteyin.'
          }
          actionLabel={canSetUp ? 'Mağazalar ve yetkiler' : undefined}
          onAction={() => navigate('/gunluk/magazalar')}
        />
      </div>
    </>
  );
}
