import type { ApiResult } from '../core/http'
import { appRequest } from '../core/http'

export interface PaymentParam {
  orderId: number
  payType: number
}

export interface PaymentResult {
  paid: boolean
  mode: string
  payStatus: number
  payUrl?: string
  paySign?: string
  outTradeNo?: string
}

export const paymentApi = {
  create: (data: PaymentParam) =>
    appRequest.post<ApiResult<PaymentResult>>('/payment/create', null, { params: data }),

  query: (orderId: number) =>
    appRequest.get<ApiResult<PaymentResult>>('/payment/query', { params: { orderId } }),
}

