import React from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import '@testing-library/jest-dom';
import OrderLinkPicker from '../handover/OrderLinkPicker';

/** Bağlanamayan sipariş seçilebilseydi makbuz ancak kayıtta, form dolduktan sonra reddedilirdi. */

const ayse = {
  orderId: 1,
  orderNumber: 'ORD1',
  customerName: 'Ayşe Yılmaz',
  phoneMatches: true,
  linkable: true,
  blockReason: null,
  lines: [{ productId: 5, productName: 'Buzdolabı Y', remaining: 1, warehouseName: 'Merkez' }],
};
const unpaid = {
  ...ayse,
  orderId: 2,
  orderNumber: 'ORD2',
  customerName: 'Mehmet Kaya',
  phoneMatches: false,
  linkable: false,
  blockReason: 'Önce ödemeyi onaylayın',
};

const show = (props) => {
  const onSelect = jest.fn();
  const onRetry = jest.fn();
  render(
    <OrderLinkPicker
      suggestions={[ayse, unpaid]}
      selection={null}
      onSelect={onSelect}
      onRetry={onRetry}
      {...props}
    />
  );
  return { onSelect, onRetry };
};

describe('OrderLinkPicker', () => {
  test('hazır seçim yapılmaz; sipariş no, müşteri, ürün ve kalan adet görünür', () => {
    show();
    screen.getAllByRole('radio').forEach((radio) => expect(radio).not.toBeChecked());
    expect(screen.getByRole('radio', { name: /ORD1.*Ayşe Yılmaz.*Buzdolabı Y, 1 adet/ })).toBeEnabled();
    expect(screen.getByText('telefon eşleşiyor')).toBeInTheDocument();
  });

  test('ödemesi bekleyen sipariş seçilemez ve nedeni yazar', () => {
    show();
    expect(screen.getByRole('radio', { name: /ORD2/ })).toBeDisabled();
    expect(screen.getByText('Önce ödemeyi onaylayın')).toBeInTheDocument();
  });

  test('sipariş ya da "Siparişe bağlama" seçilir', () => {
    const { onSelect } = show();
    fireEvent.click(screen.getByRole('radio', { name: /ORD1/ }));
    expect(onSelect).toHaveBeenLastCalledWith({ orderId: 1 });
    fireEvent.click(screen.getByRole('radio', { name: 'Siparişe bağlama' }));
    expect(onSelect).toHaveBeenLastCalledWith({ declined: true });
  });

  test('siparişler yüklenemezse yeniden denenebilir ve bağlamadan devam edilebilir', () => {
    const { onSelect, onRetry } = show({ suggestions: [], error: true });
    expect(screen.getByRole('alert')).toHaveTextContent('Siparişler yüklenemedi');
    fireEvent.click(screen.getByRole('button', { name: 'Yeniden dene' }));
    expect(onRetry).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('radio', { name: 'Siparişe bağlama' }));
    expect(onSelect).toHaveBeenCalledWith({ declined: true });
  });

  test('sipariş yokken hata gibi görünmez ve seçim istemez', () => {
    show({ suggestions: [] });
    expect(screen.getByText('Bu ürünleri ayırmış açık sipariş yok.')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByRole('radio')).not.toBeInTheDocument();
  });
});
