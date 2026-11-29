<template>
  <el-dialog :model-value="true" :title="id ? '编辑商品' : '新增商品'" width="min(940px, 96vw)" @close="$emit('close')">
    <el-alert v-if="failure" type="error" :closable="false" :title="failure" />
    <el-form v-loading="loading" label-width="100px">
      <el-tabs v-model="tab">
        <el-tab-pane label="基本信息" name="base">
          <el-form-item label="商品名称" required><el-input v-model="form.name" /></el-form-item>
          <el-form-item label="货号" required><el-input v-model="form.productSn" /></el-form-item>
          <el-form-item label="品牌"><el-select v-model="form.brandId" filterable><el-option v-for="b in brands" :key="b.id" :label="b.name" :value="b.id" /></el-select></el-form-item>
          <el-form-item label="商品分类"><el-tree-select v-model="form.productCategoryId" :data="categories" node-key="id" :props="{ label: 'name' }" check-strictly filterable /></el-form-item>
          <el-form-item label="价格"><el-input-number v-model="form.price" :min="0" :precision="2" /></el-form-item>
          <el-form-item label="原价"><el-input-number v-model="form.originalPrice" :min="0" :precision="2" /></el-form-item>
          <el-form-item label="库存"><el-input-number v-model="form.stock" :min="0" :precision="0" /></el-form-item>
          <el-form-item label="单位"><el-input v-model="form.unit" /></el-form-item>
          <el-form-item label="副标题"><el-input v-model="form.subTitle" /></el-form-item>
          <el-form-item label="商品图片"><el-input v-model="form.pic" /></el-form-item>
          <el-form-item label="描述"><el-input v-model="form.description" type="textarea" /></el-form-item>
        </el-tab-pane>
        <el-tab-pane label="规格、属性与促销" name="relations">
          <el-form-item label="促销类型"><el-select v-model="form.promotionType">
            <el-option v-for="(label, value) in ['无', '限时促销价', '会员价', '阶梯折扣', '满减', '秒杀场次']" :key="value" :label="label" :value="value" />
          </el-select></el-form-item>
          <template v-if="form.promotionType === 1">
            <el-form-item label="促销价"><el-input-number v-model="form.promotionPrice" :min="0" :precision="2" /></el-form-item>
            <el-form-item label="开始"><el-date-picker v-model="form.promotionStartTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" /></el-form-item>
            <el-form-item label="结束"><el-date-picker v-model="form.promotionEndTime" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" /></el-form-item>
          </template>
          <el-collapse>
            <el-collapse-item v-for="group in groups" :key="group.key" :title="group.title + '（' + (form[group.key]?.length || 0) + '）'" :name="group.key">
              <div v-for="(row, i) in form[group.key]" :key="row.id?.toString() ?? i" class="relation">
                <label v-for="field in group.fields" :key="field.key">{{ field.label }}
                  <el-select v-if="field.options" v-model="row[field.key]" filterable>
                    <el-option v-for="opt in options[field.options]" :key="opt.id" :label="opt.name" :value="opt.id" />
                  </el-select>
                  <el-input-number v-else-if="field.numeric" :model-value="asNumber(row[field.key])" :min="0" :precision="field.precision ?? 0" :controls="false" @update:model-value="row[field.key] = $event" />
                  <el-input v-else :model-value="String(row[field.key] ?? '')" @update:model-value="row[field.key] = $event" />
                </label>
                <el-button link type="danger" @click="form[group.key]?.splice(i, 1)">移除</el-button>
              </div>
              <el-button size="small" @click="addRow(group.key)">添加{{ group.title }}</el-button>
            </el-collapse-item>
          </el-collapse>
        </el-tab-pane>
        <el-tab-pane label="专题与优选专区" name="cms">
          <el-form-item label="专题"><el-select v-model="form.subjectIds" multiple filterable><el-option v-for="s in options.subjects" :key="s.id" :label="s.name" :value="s.id" /></el-select></el-form-item>
          <el-form-item label="优选专区"><el-select v-model="form.preferenceAreaIds" multiple filterable><el-option v-for="s in options.areas" :key="s.id" :label="s.name" :value="s.id" /></el-select></el-form-item>
        </el-tab-pane>
      </el-tabs>
    </el-form>
    <template #footer>
      <el-button @click="$emit('close')">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="loading || !ready" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>
<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { productApi, brandApi, productCategoryApi, type Brand, type ProductCategory, type EditorOption, type ProductParam, type RelationRow } from '@mall/api-sdk/admin/product'
const props = defineProps<{ id?: number }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const form = ref<Partial<ProductParam>>({})
let original: Partial<ProductParam> = {}
const loading = ref(true), ready = ref(false), saving = ref(false), failure = ref(''), tab = ref('base')
const brands = ref<Brand[]>([]), categories = ref<ProductCategory[]>([])
const options = ref<Record<'subjects' | 'areas' | 'attributes' | 'levels', EditorOption[]>>({ subjects: [], areas: [], attributes: [], levels: [] })
type GroupKey = 'skuStockList' | 'productAttributeValueList' | 'memberPriceList' | 'productLadderList' | 'productFullReductionList'
type Field = { key: string; label: string; numeric?: boolean; precision?: number; options?: 'levels' | 'attributes' }
const groups: { key: GroupKey; title: string; fields: Field[] }[] = [
  { key: 'skuStockList', title: 'SKU', fields: [
    { key: 'skuCode', label: '编码' }, { key: 'price', label: '价格', numeric: true, precision: 2 }, { key: 'stock', label: '库存', numeric: true },
    { key: 'spData', label: '规格（JSON）' }, { key: 'pic', label: '图片地址' }] },
  { key: 'productAttributeValueList', title: '属性', fields: [{ key: 'productAttributeId', label: '属性名称', options: 'attributes' }, { key: 'value', label: '属性值' }] },
  { key: 'memberPriceList', title: '会员价', fields: [{ key: 'memberLevelId', label: '会员等级', options: 'levels' }, { key: 'memberPrice', label: '会员价', numeric: true, precision: 2 }] },
  { key: 'productLadderList', title: '阶梯折扣', fields: [{ key: 'count', label: '起订件数', numeric: true }, { key: 'discount', label: '折扣系数（0～1）', numeric: true, precision: 2 }] },
  { key: 'productFullReductionList', title: '满减', fields: [{ key: 'fullPrice', label: '满（元）', numeric: true, precision: 2 }, { key: 'reducePrice', label: '减（元）', numeric: true, precision: 2 }] },
]
const asNumber = (v: RelationRow[string]) => v == null || v === '' ? undefined : Number(v)
function addRow(key: GroupKey) { (form.value[key] ??= []).push({}) }
onMounted(async () => {
  try {
    const [b, c, o, product] = await Promise.all([brandApi.listAll(), productCategoryApi.listWithChildren(), productApi.editorOptions(),
      props.id ? productApi.getUpdateInfo(props.id) : undefined])
    brands.value = b.data.data
    categories.value = c.data.data
    options.value = o.data.data
    if (props.id && !product?.data.data) throw new Error('找不到商品')
    original = product?.data.data ?? {}
    form.value = product ? structuredClone(original) : { promotionType: 0, price: 0, stock: 0 }
    ready.value = true
  } catch (e) { failure.value = (e as Error).message || '加载商品失败' }
  finally { loading.value = false }
})
function changes(row: Record<string, unknown>, before: Record<string, unknown>) {
  return Object.fromEntries(Object.entries(row).filter(([k, v]) => JSON.stringify(v) !== JSON.stringify(before[k])))
}
function categoryName(items: ProductCategory[], id?: number): string | undefined {
  for (const item of items) {
    if (item.id === id) return item.name
    const child = categoryName(item.children ?? [], id)
    if (child) return child
  }
}
async function save() {
  if (saving.value) return
  if (!form.value.name?.trim() || !form.value.productSn?.trim()) { ElMessage.warning('请输入名称和货号'); return }
  saving.value = true
  try {
    const values = form.value
    if (values.brandId !== original.brandId) values.brandName = brands.value.find(b => b.id === values.brandId)?.name
    if (values.productCategoryId !== original.productCategoryId) values.productCategoryName = categoryName(categories.value, values.productCategoryId)
    const patch = changes({ ...values }, { ...original }) as Partial<ProductParam>
    if (patch.skuStockList) {
      const prior = new Map(original.skuStockList?.map(row => [row.id, row]))
      patch.skuStockList = patch.skuStockList.map(row => row.id ? { id: row.id, ...changes(row, prior.get(row.id) ?? {}) } as RelationRow : row)
    }
    if (props.id) {
      if (Object.keys(patch).length) await productApi.update(props.id, patch)
    } else await productApi.create(patch)
    ElMessage.success('保存成功'); emit('saved'); emit('close')
  } catch (e) { ElMessage.error((e as Error).message || '保存失败') }
  finally { saving.value = false }
}
</script>
<style scoped>
.relation { display: flex; align-items: end; flex-wrap: wrap; gap: 8px; margin-bottom: 12px; }
.relation label { flex: 1 1 116px; min-width: 0; }
.relation :deep(.el-input-number), .relation :deep(.el-select) { width: 100%; }
</style>
