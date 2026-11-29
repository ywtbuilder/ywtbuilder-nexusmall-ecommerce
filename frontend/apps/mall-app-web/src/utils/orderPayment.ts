import { paymentApi } from '@mall/api-sdk/app'
import { showToast } from 'vant'

export async function payOrder(orderId: number): Promise<void> {
  const { data: { data } } = await paymentApi.create({ orderId, payType: 1 })
  if (data.paid) {
    showToast(data.mode === 'mock' ? '模拟支付完成' : '订单已支付')
  } else if (data.payUrl) {
    window.location.assign(data.payUrl)
  } else {
    throw new Error('未取得支付链接')
  }
}
