import React, { useRef, useState } from 'react';
import { fireEvent, render, screen, within } from '@testing-library/react';
import '@testing-library/jest-dom';
import axios from 'axios';
import ShortageConfirmDialog from '../handover/ShortageConfirmDialog';

jest.mock('axios', () => ({ get: jest.fn() }));

/**
 * Eksik iki ayrı şey olabilir: girişi unutulmuş mal ya da rafta duran ama başkasına ayrılmış mal.
 * Pencere ikisini ayırt ettirmeli; onaylanan sayı kullanıcının gördüğü sayı olmalı.
 */

const washer = {
  stockId: 12,
  productId: 7,
  productName: 'Çamaşır Makinesi X',
  warehouseName: 'Merkez',
  available: 1,
  requested: 3,
  shortage: 2,
  onShelf: 1,
};
const fridge = {
  stockId: 10,
  productId: 5,
  productName: 'Buzdolabı Y',
  warehouseName: 'Merkez',
  available: 0,
  requested: 2,
  shortage: 2,
  onShelf: 2,
};
const ayse = {
  orderId: 1,
  orderNumber: 'ORD1',
  customerName: 'Ayşe Yılmaz',
  linkable: true,
  blockReason: null,
  lines: [{ productId: 5, productName: 'Buzdolabı Y', remaining: 2, warehouseName: 'Merkez' }],
};

const open = (props) => {
  const handlers = { onConfirm: jest.fn(), onClose: jest.fn(), onLinkOrder: jest.fn() };
  const view = render(<ShortageConfirmDialog shortages={[washer, fridge]} {...handlers} {...props} />);
  const rerender = (next) =>
    view.rerender(<ShortageConfirmDialog shortages={[washer, fridge]} {...handlers} {...props} {...next} />);
  return { ...handlers, rerender };
};
const row = (name) => screen.getAllByRole('listitem').find((item) => within(item).queryByText(name));
const confirmButton = () => screen.getByRole('button', { name: 'Eksiğe düşerek kaydet' });

describe('ShortageConfirmDialog', () => {
  test('her ürünün kullanılabilir, çıkan ve eksik adedini yazar', () => {
    open();
    expect(screen.getByRole('dialog', { name: /Stok yetmiyor. Yine de çıkış yapılsın mı/ })).toBeVisible();
    expect(row('Çamaşır Makinesi X')).toHaveTextContent('kullanılabilir 1, çıkan 3');
    expect(row('Çamaşır Makinesi X')).toHaveTextContent('2 eksik');
    expect(row('Çamaşır Makinesi X')).not.toHaveTextContent('Rafta');
    expect(screen.getByText(/girişi unutulmuş olabilir/)).toBeInTheDocument();
  });

  test('rafta mal varsa tutan sipariş görünür ve bağlanabilir', () => {
    const { onLinkOrder } = open({ suggestions: [ayse] });
    expect(row('Buzdolabı Y')).toHaveTextContent('Rafta 2 adet var: ORD1, Ayşe Yılmaz için 2 adet ayrılmış.');
    expect(within(row('Buzdolabı Y')).queryByRole('button', { name: /Rezerveyi/ })).not.toBeInTheDocument();
    fireEvent.click(within(row('Buzdolabı Y')).getByRole('button', { name: /Bu siparişe bağla/ }));
    expect(onLinkOrder).toHaveBeenCalledWith(1);
  });

  test('ödemesi beklenen sipariş nedeniyle birlikte görünür, bağlanamaz', () => {
    open({ suggestions: [{ ...ayse, linkable: false, blockReason: 'Önce ödemeyi onaylayın' }] });
    expect(row('Buzdolabı Y')).toHaveTextContent('Önce ödemeyi onaylayın');
    expect(screen.queryByRole('button', { name: /Bu siparişe bağla/ })).not.toBeInTheDocument();
  });

  test('makbuz zaten bir siparişe bağlıysa başka siparişe geçiş önerilmez', () => {
    open({ suggestions: [ayse], linkedOrderId: 9 });
    expect(row('Buzdolabı Y')).toHaveTextContent('Ayşe Yılmaz için 2 adet ayrılmış');
    expect(screen.queryByRole('button', { name: /Bu siparişe bağla/ })).not.toBeInTheDocument();
  });

  test('tutan sipariş bilinmiyorsa rezerve dökümü pencerenin üstünde açılır', async () => {
    axios.get.mockResolvedValue({
      data: {
        reserved: 2,
        unexplained: 0,
        lines: [{ source: 'SCHEDULED', reference: 'DCM-7', customerName: 'Mehmet Kaya', quantity: 2 }],
      },
    });
    const { onClose } = open();
    fireEvent.click(within(row('Buzdolabı Y')).getByRole('button', { name: /Rezerveyi kim tutuyor/ }));

    expect(await screen.findByText('DCM-7')).toBeInTheDocument();
    fireEvent.keyDown(screen.getByRole('dialog', { name: /Rezerveyi kim/ }), { key: 'Escape' });
    expect(screen.queryByText('DCM-7')).not.toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });

  test('sipariş ayrılanın bir kısmını tutuyorsa yalnızca o kadarı yazar, kalanı dökümden bulunur', async () => {
    axios.get.mockResolvedValue({
      data: {
        reserved: 5,
        unexplained: 0,
        lines: [{ source: 'SCHEDULED', reference: 'DCM-7', customerName: 'Mehmet Kaya', quantity: 4 }],
      },
    });
    open({
      shortages: [{ ...fridge, onShelf: 5 }],
      suggestions: [{ ...ayse, lines: [{ ...ayse.lines[0], remaining: 1 }] }],
    });
    expect(row('Buzdolabı Y')).toHaveTextContent('Rafta 5 adet var: ORD1, Ayşe Yılmaz için 1 adet ayrılmış.');
    expect(row('Buzdolabı Y')).toHaveTextContent('4 adet daha ayrılmış.');

    fireEvent.click(within(row('Buzdolabı Y')).getByRole('button', { name: /Rezerveyi kim tutuyor/ }));
    expect(await screen.findByText('DCM-7')).toBeInTheDocument();
  });

  test('iki siparişin her biri kendi adediyle görünür', () => {
    const mehmet = { ...ayse, orderId: 2, orderNumber: 'ORD2', customerName: 'Mehmet Kaya' };
    open({
      shortages: [{ ...fridge, onShelf: 5 }],
      suggestions: [ayse, { ...mehmet, lines: [{ ...ayse.lines[0], remaining: 3 }] }],
    });
    expect(row('Buzdolabı Y')).toHaveTextContent('ORD1, Ayşe Yılmaz için 2 adet ayrılmış.');
    expect(row('Buzdolabı Y')).toHaveTextContent('ORD2, Mehmet Kaya için 3 adet ayrılmış.');
    expect(row('Buzdolabı Y')).not.toHaveTextContent('adet daha');
  });

  test('raftakinden fazlası ayrılmışsa sipariş raftakini karşılasa da öbür ayıranlar gizlenmez', () => {
    open({ shortages: [{ ...fridge, available: -3 }], suggestions: [ayse] });
    expect(row('Buzdolabı Y')).toHaveTextContent('3 adet daha ayrılmış.');
    expect(within(row('Buzdolabı Y')).getByRole('button', { name: /Rezerveyi kim tutuyor/ })).toBeVisible();
  });

  test('sayılar değişince bunu söyler', () => {
    const { rerender } = open();
    expect(screen.queryByText(/Stok bu arada değişti/)).not.toBeInTheDocument();
    rerender({ shortages: [{ ...washer, available: 0, shortage: 3 }] });
    expect(screen.getByText(/Stok bu arada değişti/)).toBeInTheDocument();
  });

  test('kaydederken kapanmaz ve ikinci kez onaylanmaz', () => {
    const { onClose, onConfirm } = open({ busy: true });
    fireEvent.keyDown(screen.getByRole('dialog'), { key: 'Escape' });
    fireEvent.click(screen.getByRole('button', { name: 'Geri dön' }));
    fireEvent.click(confirmButton());
    expect(onClose).not.toHaveBeenCalled();
    expect(onConfirm).not.toHaveBeenCalled();
  });

  test('odak pencerede döner, kaydederken de dışarı kaçmaz', () => {
    const { rerender } = open({ shortages: [washer] });
    const dialog = screen.getByRole('dialog');
    expect(dialog).toHaveFocus();
    confirmButton().focus();
    fireEvent.keyDown(dialog, { key: 'Tab' });
    expect(screen.getByRole('button', { name: 'Geri dön' })).toHaveFocus();
    fireEvent.keyDown(dialog, { key: 'Tab', shiftKey: true });
    expect(confirmButton()).toHaveFocus();

    rerender({ busy: true });
    expect(dialog).toHaveFocus();
    // fireEvent yalnızca varsayılan davranış engellenmişse false döner.
    expect(fireEvent.keyDown(dialog, { key: 'Tab' })).toBe(false);
    expect(dialog).toHaveFocus();
  });

  test('kapanınca odak verilen düğmeye döner', () => {
    const Host = () => {
      const saveRef = useRef(null);
      const [shown, setShown] = useState(true);
      return (
        <>
          <button ref={saveRef}>Kaydet</button>
          {shown && (
            <ShortageConfirmDialog
              shortages={[washer]}
              onConfirm={() => {}}
              onClose={() => setShown(false)}
              returnFocusRef={saveRef}
            />
          )}
        </>
      );
    };
    render(<Host />);
    fireEvent.click(screen.getByRole('button', { name: 'Geri dön' }));
    expect(screen.getByRole('button', { name: 'Kaydet' })).toHaveFocus();
  });
});
