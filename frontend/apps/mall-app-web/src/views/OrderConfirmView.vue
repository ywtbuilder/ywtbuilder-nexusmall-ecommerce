<template>
  <div class="order-confirm">
    <van-nav-bar title="确认订单" left-arrow @click-left="$router.back()" />

    <template v-if="confirmData">
      <!-- 收货地址 -->
      <van-contact-card
        v-if="selectedAddress"
        type="edit"
        :name="selectedAddress.name"
        :tel="selectedAddress.phoneNumber"
        @click="showAddressPicker = true"
      />
      <van-contact-card v-else type="add" add-text="选择收货地址" @click="showAddressPicker = true" />

      <!-- 商品列表 -->
      <van-card
        v-for="item in confirmData.cartPromotionItemList"
        :key="item.id"
        :num="item.quantity"
        :price="String(item.price ?? 0)"
        :title="item.productName"
        :thumb="item.productPic"
        :desc="item.checkoutSubtotal != null ? '小计 ¥' + item.checkoutSubtotal.toFixed(2) : undefined"
      />

      <van-cell-group inset title="优惠">
        <van-cell title="优惠券">
          <select v-model="coupon" aria-label="选择优惠券" @change="refresh">
            <option :value="undefined">不使用优惠券</option>
            <option v-for="offer in confirmData.couponHistoryDetailList" :key="offer.historyId" :value="offer.historyId">
              {{ offer.couponName }}（减 ¥{{ offer.couponAmount }}）
            </option>
          </select>
        </van-cell>
        <van-field v-model="points" type="digit" label="使用积分" :placeholder="availablePoints" @blur="refresh" />
      </van-cell-group>

      <!-- 金额明细 -->
      <van-cell-group inset style="margin-top: 12px">
        <van-cell title="商品合计" :value="`¥${confirmData.calcAmount?.totalAmount ?? 0}`" />
        <van-cell title="运费" :value="`¥${confirmData.calcAmount?.freightAmount ?? 0}`" />
        <van-cell title="优惠券抵扣" :value="`-¥${confirmData.calcAmount?.couponAmount ?? 0}`" />
        <van-cell title="积分抵扣" :value="`-¥${confirmData.calcAmount?.integrationAmount ?? 0}`" />
        <van-cell title="活动优惠" :value="`-¥${confirmData.calcAmount?.promotionAmount ?? 0}`" />
      </van-cell-group>

      <!-- 备注 -->
      <van-cell-group inset style="margin-top: 12px">
        <van-field v-model="note" label="备注" placeholder="选填" />
      </van-cell-group>
    </template>

    <van-skeleton v-else :row="6" style="padding: 16px" />

    <van-submit-bar
      :price="(confirmData?.calcAmount?.payAmount ?? 0) * 100"
      button-text="提交订单"
      @submit="submitOrder"
      :loading="submitting || quoting"
      :disabled="!quoteValid || quoting || submitting"
    />

    <!-- 地址选择弹窗 -->
    <van-popup v-model:show="showAddressPicker" round position="bottom" style="max-height: 60vh; padding: 16px;">
      <router-link v-if="!confirmData?.memberReceiveAddressList?.length" to="/address">添加收货地址</router-link>
      <div v-for="addr in confirmData?.memberReceiveAddressList" :key="addr.id"
        :class="['address-item', { active: selectedAddress?.id === addr.id }]"
        @click="selectedAddress = addr; showAddressPicker = false"
      >
        <div><strong>{{ addr.name }}</strong> {{ addr.phoneNumber }}</div>
        <div style="color: #666; font-size: 13px">{{ addr.province }}{{ addr.city }}{{ addr.region }}{{ addr.detailAddress }}</div>
      </div>
    </van-popup>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  NavBar as VanNavBar, ContactCard as VanContactCard, Card as VanCard,
  CellGroup as VanCellGroup, Cell as VanCell, Field as VanField,
  SubmitBar as VanSubmitBar, Skeleton as VanSkeleton, Popup as VanPopup, showToast,
} from 'vant'
import { portalOrderApi } from '@mall/api-sdk/app'
import type { ConfirmOrder, MemberAddress } from '@mall/api-sdk/app/order'

const route = useRoute()
const router = useRouter()
const confirmData = ref<ConfirmOrder | null>(null)
const selectedAddress = ref<MemberAddress | null>(null)
const note = ref('')
const submitting = ref(false)
const showAddressPicker = ref(false)

const cartIds = String(route.query.cartIds ?? '').split(',').filter(Boolean).map(Number)
const coupon = ref<number>()
const points = ref('')
const quoting = ref(false)
const quoteValid = ref(false)
const requestKey = Array.from(crypto.getRandomValues(new Uint8Array(16)), byte => byte.toString(16).padStart(2, '0')).join('')
let revision = 0
const availablePoints = computed(() => {
  const rule = confirmData.value?.integrationConsumeSetting
  return `可用 ${confirmData.value?.memberIntegration ?? 0}，每 ${rule?.deductionPerAmount ?? 100} 分抵 1 元`
})
async function refresh() {
  const current = ++revision
  quoteValid.value = false
  quoting.value = true
  try {
    const { data } = await portalOrderApi.generateConfirmOrder(cartIds, coupon.value, Number(points.value))
    if (current !== revision) return
    confirmData.value = data.data
    const addresses = data.data.memberReceiveAddressList ?? []
    selectedAddress.value = addresses.find(a => a.id === selectedAddress.value?.id)
      ?? addresses.find(a => a.defaultStatus === 1) ?? addresses[0] ?? null
    quoteValid.value = true
  } catch (error) {
    if (current === revision) showToast((error as Error).message || '结算信息加载失败')
  } finally {
    if (current === revision) quoting.value = false
  }
}
onMounted(() => {
  if (!cartIds.length) { showToast('请选择商品'); router.back(); return }
  void refresh()
})

async function submitOrder() {
  if (submitting.value || quoting.value || !quoteValid.value) return
  if (!selectedAddress.value) { showToast('请选择收货地址'); return }
  submitting.value = true
  try {
    await portalOrderApi.generateOrder({
      requestKey, couponHistoryId: coupon.value, useIntegration: Number(points.value),
      expectedPayAmount: confirmData.value?.calcAmount?.payAmount,
      memberReceiveAddressId: selectedAddress.value.id,
      payType: 0,
      cartIds,
      note: note.value,
    })
    showToast('下单成功')
    router.replace('/order/list')
  } catch (e: unknown) {
    showToast((e as Error).message || '下单失败')
    void refresh()
  } finally { submitting.value = false }
}
</script>

<style scoped>
.order-confirm { padding-bottom: 60px; min-height: 100vh; background: var(--t-bg); }
.address-item {
  padding: 14px;
  border-bottom: 1px solid var(--t-border-light);
  cursor: pointer;
  transition: background var(--t-dur) var(--t-ease);
}
.address-item.active {
  background: var(--t-primary-bg);
}
</style>

