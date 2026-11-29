<template>
  <main class="brands">
    <van-nav-bar :title="brand?.name || '品牌馆'" left-arrow @click-left="router.back()" />
    <van-loading v-if="loading" />
    <van-empty v-else-if="error" :description="error"><van-button size="small" @click="load(page)">重试</van-button></van-empty>
    <template v-else-if="brandId && brand">
      <header>
        <img v-if="brand.logo" :src="brand.logo" :alt="brand.name" />
        <div><h1>{{ brand.name }}</h1><p v-if="brand.brandStory">{{ brand.brandStory }}</p></div>
        <van-button size="small" :loading="following" @click="toggleFollow">{{ followed ? '取消关注' : '关注品牌' }}</van-button>
      </header>
      <h2>在售商品</h2>
      <div class="cards">
        <router-link v-for="p in products" :key="p.id" :to="'/product/' + p.id">
          <img v-if="p.pic" :src="p.pic" :alt="p.name" loading="lazy" /><span>{{ p.name }}</span><strong>¥{{ Number(p.price ?? 0).toFixed(2) }}</strong>
        </router-link>
      </div>
      <van-empty v-if="!products.length" description="这个品牌暂无在售商品" />
    </template>
    <template v-else>
      <div class="cards">
        <router-link v-for="b in brands" :key="b.id" :to="'/brands/' + b.id">
          <img v-if="b.logo" :src="b.logo" :alt="b.name" loading="lazy" /><span>{{ b.name }}</span>
        </router-link>
      </div>
      <van-empty v-if="!brands.length" description="暂无品牌" />
    </template>
    <van-pagination v-if="!loading && !error && pages > 1" :model-value="page" :page-count="pages" @change="load" />
  </main>
</template>
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { NavBar as VanNavBar, Loading as VanLoading, Empty as VanEmpty, Button as VanButton, Pagination as VanPagination, showToast } from 'vant'
import { buyerBrandApi, type BrandInfo, type ProductInfo } from '@mall/api-sdk/app/product'
import { memberAttentionApi } from '@mall/api-sdk/app/member'

const route = useRoute(), router = useRouter()
const brandId = computed(() => Number(route.params.id || 0))
const brand = ref<BrandInfo | null>(null), brands = ref<BrandInfo[]>([]), products = ref<ProductInfo[]>([])
const page = ref(1), pages = ref(0), loading = ref(false), error = ref('')
const followed = ref(false), following = ref(false)
let generation = 0

async function load(next: number) {
  const seq = ++generation
  const id = brandId.value
  loading.value = true
  error.value = ''
  try {
    if (id) {
      const [detail, items] = await Promise.all([buyerBrandApi.detail(id), buyerBrandApi.products(id, next)])
      if (seq !== generation) return
      brand.value = detail.data.data
      if (!brand.value) throw new Error('找不到这个品牌')
      products.value = items.data.data.list
      pages.value = items.data.data.totalPage
      if (localStorage.getItem('token')) {
        void memberAttentionApi.detail(id).then(res => {
          if (seq === generation) followed.value = !!res.data.data
        }).catch(() => {})
      }
    } else {
      const res = await buyerBrandApi.list(next)
      if (seq !== generation) return
      brands.value = res.data.data.list
      pages.value = res.data.data.totalPage
    }
    page.value = next
  } catch (e) {
    if (seq === generation) error.value = e instanceof Error ? e.message : '品牌加载失败'
  } finally {
    if (seq === generation) loading.value = false
  }
}
async function toggleFollow() {
  if (!localStorage.getItem('token')) { await router.push('/login'); return }
  const b = brand.value
  if (!b || following.value) return
  following.value = true
  try {
    if (followed.value) await memberAttentionApi.delete(b.id)
    else await memberAttentionApi.add({ brandId: b.id, brandName: b.name, brandLogo: b.logo })
    if (brandId.value === b.id) followed.value = !followed.value
  } catch { showToast('关注状态更新失败') }
  finally { following.value = false }
}
watch(brandId, () => { brand.value = null; followed.value = false; void load(1) }, { immediate: true })
</script>
<style scoped>
.brands { max-width: 960px; margin: auto; padding: 12px; }
header { display: flex; gap: 16px; align-items: center; padding: 20px 0; }
header img { width: 76px; object-fit: contain; }
header div { flex: 1; }
h1, h2 { font-size: 20px; }
.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(135px, 1fr)); gap: 12px; margin: 16px 0; }
.cards a { display: grid; align-content: start; gap: 8px; padding: 12px; background: white; color: inherit; border-radius: 8px; }
.cards img { width: 100%; height: 110px; object-fit: contain; }
strong { color: #c51624; }
</style>
