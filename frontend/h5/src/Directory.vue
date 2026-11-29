<script setup lang="ts">
import { onMounted, ref } from "vue";
import { Button as VanButton } from "vant";
import "vant/es/button/style";
import PriceQuote from "./PriceQuote.vue";
import type { CurrentPrice } from "../../shared/pricing";
import {
  api,
  errorText,
  type Page,
  type Station,
  type ResponseBody,
} from "../../shared/api";
const rows = ref<Station[]>([]),
  cursor = ref<string | null>(null),
  busy = ref(false),
  error = ref("");
const priceStation = ref(""),
  price = ref<CurrentPrice | null>(null),
  priceBusy = ref(false),
  priceError = ref("");
let priceRequest = 0;
async function lookupPrice(id: string) {
  const request = ++priceRequest;
  priceStation.value = id;
  priceBusy.value = true;
  priceError.value = "";
  try {
    const { data } = await api.get<ResponseBody<CurrentPrice | null>>(
      `/stations/${id}/current-price`,
    );
    if (request === priceRequest) price.value = data.data;
  } catch (e) {
    if (request === priceRequest) priceError.value = errorText(e);
  } finally {
    if (request === priceRequest) priceBusy.value = false;
  }
}
async function load(more = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<Page<Station>>>("/stations", {
      params: { afterId: more ? cursor.value : "0" },
    });
    if (!more) {
      priceRequest++;
      priceStation.value = "";
    }
    rows.value = more ? [...rows.value, ...data.data.items] : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
onMounted(() => load());
</script>
<template>
  <main class="directory">
    <header>
      <div class="brand">
        <span class="mark" aria-hidden="true">ϟ</span> 星能充
        <small>StarCharge</small>
      </div>
      <nav><router-link to="/membership-plans">会员套餐</router-link><router-link to="/account">车主账户</router-link></nav>
    </header>
    <section class="title">
      <h1>找充电站</h1>
      <van-button size="small" plain round :loading="busy" @click="load()"
        >刷新站点</van-button
      >
    </section>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-else-if="busy && !rows.length">正在查询站点…</p>
    <p v-else-if="!rows.length" class="muted">当前还没有公开站点。</p>
    <article v-for="s in rows" :key="s.id">
      <div class="city">{{ s.city }}</div>
      <h2>{{ s.name }}</h2>
      <p>{{ s.address }}</p>
      <p v-if="s.openingHours">营业时间 · {{ s.openingHours }}</p>
      <p v-if="s.contactPhone">
        联系电话 · <a :href="'tel:' + s.contactPhone">{{ s.contactPhone }}</a>
      </p>
      <van-button
        size="small"
        plain
        round
        class="price-button"
        :loading="priceStation === s.id && priceBusy"
        @click="lookupPrice(s.id)"
        >{{ priceStation === s.id ? "刷新费率" : "查看费率" }}</van-button
      >
      <div v-if="priceStation === s.id && !priceBusy" aria-live="polite">
        <p v-if="priceError" class="error">{{ priceError }}</p>
        <PriceQuote v-else :price="price" />
      </div>
    </article>
    <van-button v-if="cursor" block plain :loading="busy" @click="load(true)"
      >加载更多站点</van-button
    >
  </main>
</template>
<style scoped>
.directory {
  max-width: 620px;
  margin: auto;
  padding: 0 20px 48px;
}
header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 25px 0;
  border-bottom: 1px solid var(--line);
}
nav { display: flex; gap: 12px; flex-wrap: wrap; }
.title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 32px 0 22px;
}
.title h1 {
  margin: 0;
  font-size: 32px;
  letter-spacing: -0.04em;
}
.city {
  color: var(--brand);
  font-size: 13px;
  font-weight: 650;
}
article {
  background: white;
  border: 1px solid var(--line);
  border-left: 4px solid #369c7e;
  padding: 20px;
  margin: 12px 0;
  border-radius: 10px;
}
article h2 {
  margin: 8px 0;
  font-size: 20px;
}
article p {
  margin: 0;
  color: #536662;
  line-height: 1.6;
}
.price-button {
  margin: 10px 0;
}
.brand small {
  font-size: 13px;
}
</style>
