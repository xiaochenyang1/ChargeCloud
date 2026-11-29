<script setup lang="ts">
import { ref, watch } from "vue";
import axios from "axios";
import PriceQuote from "./PriceQuote.vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import {
  gunType,
  gunLabel,
  connectionLabel,
  type ScannedGun,
} from "../../shared/equipment";
const props = defineProps<{ token: string }>();
const gun = ref<ScannedGun | null>(null),
  error = ref(""),
  attempt = ref(0);
watch(
  [() => props.token, attempt],
  async ([token], _, onCleanup) => {
    const abort = new AbortController();
    onCleanup(() => abort.abort());
    gun.value = null;
    error.value = "";
    try {
      const { data } = await api.get<ResponseBody<ScannedGun>>(
        `/scan/guns/${encodeURIComponent(token)}`,
        { signal: abort.signal },
      );
      gun.value = data.data;
    } catch (e) {
      if (!abort.signal.aborted)
        error.value =
          axios.isAxiosError(e) && e.response?.status === 404
            ? "该充电枪当前不可供车主查询。"
            : errorText(e);
    }
  },
  { immediate: true },
);
</script>
<template>
  <main class="scan">
    <header class="brand">
      <span class="mark" aria-hidden="true">ϟ</span> 星能充
    </header>
    <h1>充电枪详情</h1>
    <section v-if="gun">
      <h2>{{ gun.stationName }}</h2>
      <p class="muted">{{ gun.address }}</p>
      <dl>
        <dt>设备编号</dt>
        <dd>{{ gun.deviceCode }}</dd>
        <dt>枪号</dt>
        <dd>{{ gun.gunNo }}</dd>
        <dt>充电类型</dt>
        <dd>{{ gunType(gun.connectorType) }}</dd>
        <dt>最大功率</dt>
        <dd>{{ gun.maxPowerKw }} kW</dd>
        <dt>设备连接</dt>
        <dd>{{ connectionLabel(gun.connectionStatus) }}</dd>
        <dt>枪位状态</dt>
        <dd>{{ gunLabel(gun.gunStatus) }}</dd>
      </dl>
      <h2>当前费率</h2>
      <PriceQuote :price="gun.currentPrice" />
      <button @click="attempt++">刷新状态与费率</button>
    </section>
    <section v-else-if="error">
      <p class="error" role="alert">{{ error }}</p>
      <button @click="attempt++">重新查询</button>
    </section>
    <p v-else>正在读取充电枪资料…</p>
    <router-link :to="{ path: '/account', query: { gun: token } }"
      >车主账户</router-link
    >
    ·
    <router-link to="/">查看公开站点</router-link>
  </main>
</template>
<style scoped>
.scan {
  max-width: 560px;
  margin: auto;
  padding: 24px 20px;
}
.scan header {
  border-bottom: 1px solid var(--line);
  padding-bottom: 20px;
}
.scan h1 {
  font-size: 30px;
  margin: 28px 0 18px;
}
.scan section {
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 22px;
  margin-bottom: 20px;
}
.scan h2 {
  font-size: 21px;
}
.scan dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 14px;
}
.scan dt {
  color: #55716a;
}
.scan dd {
  margin: 0;
  text-align: right;
  overflow-wrap: anywhere;
}
.scan a,
.scan button {
  color: var(--brand);
}
.scan button {
  padding: 6px 12px;
}
</style>
