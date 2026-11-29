<template>
  <main>
    <van-nav-bar title="限时秒杀" left-arrow @click-left="$router.back()" />
    <van-loading v-if="loading" />
    <van-empty v-else-if="error" description="场次加载失败"><van-button size="small" @click="load">重试</van-button></van-empty>
    <van-empty v-else-if="!offers.length" description="当前没有正在进行的秒杀" />
    <template v-else>
      <van-tabs v-model:active="active">
        <van-tab v-for="session in sessions" :key="session.sessionId" :name="session.sessionId" :title="session.sessionName || '秒杀场次'">
          <p>北京时间 {{ session.startTime }} 至 {{ session.endTime }}</p>
          <router-link v-for="p in offers.filter(o => o.sessionId === session.sessionId)" :key="p.id" :to="'/product/' + p.id">
            <van-card :title="p.name" :thumb="p.pic" :desc="p.campaign" :price="Number(p.price).toFixed(2)" />
          </router-link>
        </van-tab>
      </van-tabs>
    </template>
  </main>
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { Button as VanButton, Card as VanCard, Empty as VanEmpty, Loading as VanLoading, NavBar as VanNavBar, Tabs as VanTabs, Tab as VanTab } from 'vant'
import { homeApi, type FlashProduct } from '@mall/api-sdk/app/home'
const offers = ref<FlashProduct[]>([]), active = ref<number>(), loading = ref(true), error = ref(false)
const sessions = computed(() => [...new Map(offers.value.map(o => [o.sessionId, o])).values()])
async function load() {
  loading.value = true; error.value = false
  try {
    offers.value = (await homeApi.flash()).data.data
    active.value = sessions.value[0]?.sessionId
  } catch { error.value = true }
  finally { loading.value = false }
}
onMounted(load)
</script>
<style scoped>main { max-width: 760px; margin: auto; } p { padding: 8px 16px; }</style>
