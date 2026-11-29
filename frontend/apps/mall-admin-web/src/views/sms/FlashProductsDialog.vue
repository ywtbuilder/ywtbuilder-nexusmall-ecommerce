<template>
  <el-dialog :model-value="true" title="场次商品" width="min(820px, 96vw)" @close="$emit('close')">
    <el-table :data="rows" v-loading="loading">
      <el-table-column prop="productId" label="商品 ID" />
      <el-table-column prop="flashPromotionPrice" label="秒杀价" />
      <el-table-column prop="flashPromotionCount" label="剩余数量" />
      <el-table-column prop="flashPromotionLimit" label="每人限购" />
      <el-table-column label="操作"><template #default="{ row }"><el-button link @click="edit(row)">编辑</el-button><el-button link type="danger" @click="remove(row.id)">移除</el-button></template></el-table-column>
    </el-table>
    <el-pagination :total="total" :page-size="10" :current-page="page" layout="prev, pager, next" @current-change="load" />
    <el-divider>{{ form.id ? '编辑场次商品' : '添加场次商品' }}</el-divider>
    <el-form label-width="110px">
      <el-form-item label="商品">
        <el-select v-model="form.productId" :disabled="!!form.id" filterable remote :remote-method="find" placeholder="输入商品名或货号" @visible-change="(v: boolean) => v && find('')">
          <el-option v-for="p in products" :key="p.id" :label="p.name + '（' + p.id + '）'" :value="p.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="秒杀价"><el-input-number v-model="form.flashPromotionPrice" :precision="2" :min="0" /></el-form-item>
      <el-form-item label="剩余数量"><el-input-number v-model="form.flashPromotionCount" :precision="0" :min="0" /></el-form-item>
      <el-form-item label="每人限购"><el-input-number v-model="form.flashPromotionLimit" :precision="0" :min="0" />（0 为不限）</el-form-item>
      <el-form-item><el-button type="primary" :loading="saving" @click="save">保存</el-button><el-button v-if="form.id" @click="edit()">取消编辑</el-button></el-form-item>
    </el-form>
  </el-dialog>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { flashProductRelationApi as api, type FlashPromotionProductRelation as Relation } from '@mall/api-sdk/admin/marketing'
import { productApi, type Product } from '@mall/api-sdk/admin/product'
const props = defineProps<{ campaign: number; session: number }>()
defineEmits<{ close: [] }>()
const rows = ref<Relation[]>([]), products = ref<Product[]>([]), form = ref<Partial<Relation>>({})
const page = ref(1), total = ref(0), loading = ref(false), saving = ref(false)
let before: Partial<Relation> = {}
function edit(row?: Relation) {
  before = row ? { ...row } : {}
  form.value = row ? { ...row } : { flashPromotionCount: 1, flashPromotionLimit: 1 }
}
async function load(n: number) {
  loading.value = true
  try {
    const { data } = await api.list({ flashPromotionId: props.campaign, flashPromotionSessionId: props.session, pageNum: n, pageSize: 10 })
    rows.value = data.data.list; total.value = data.data.total; page.value = n
  } finally { loading.value = false }
}
async function find(keyword: string) { products.value = (await productApi.simpleList(keyword)).data.data }
async function save() {
  const row = form.value
  if (!row.productId || row.flashPromotionPrice == null || row.flashPromotionCount == null) { ElMessage.warning('请选择商品并填写价格、数量'); return }
  saving.value = true
  try {
    if (row.id) {
      const patch = Object.fromEntries(Object.entries(row).filter(([k,v]) => before[k as keyof Relation] !== v))
      if (Object.keys(patch).length) await api.update(row.id, { ...patch, id: row.id })
    } else await api.create([{ ...row, flashPromotionId: props.campaign, flashPromotionSessionId: props.session }])
    edit(); await load(page.value); ElMessage.success('已保存')
  } catch (e) { ElMessage.error((e as Error).message) }
  finally { saving.value = false }
}
async function remove(id: number) {
  await ElMessageBox.confirm('从本场次移除该商品？')
  await api.delete(id); edit(); await load(1)
}
onMounted(() => { edit(); void load(1) })
</script>
