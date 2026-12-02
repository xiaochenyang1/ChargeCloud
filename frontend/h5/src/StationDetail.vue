<script setup lang="ts">
import { ref, watch } from "vue";
import { isAxiosError } from "axios";
import { Button as VanButton, Icon as VanIcon } from "vant";
import { api, errorText, type ListedStation, type ResponseBody } from "../../shared/api";
import type { CurrentPrice } from "../../shared/pricing";
import PriceQuote from "./PriceQuote.vue";

type ConnectorAvailability = { gunCount: number; availableGunCount: number };
type StationDetail = ListedStation & {
  ac: ConnectorAvailability;
  dc: ConnectorAvailability;
  currentPrice: CurrentPrice | null;
};
const props = defineProps<{ stationId: string }>();
const station = ref<StationDetail | null>(null);
const busy = ref(false);
const error = ref("");
const retryable = ref(false);
const refresh = ref(0);

watch([() => props.stationId, refresh], async ([id], _, onCleanup) => {
  station.value = null;
  error.value = "";
  retryable.value = false;
  busy.value = false;
  if (!/^[1-9]\d{0,18}$/.test(id) || (id.length === 19 && id > "9223372036854775807")) {
    error.value = "站点链接无效，请返回找站页。";
    return;
  }
  const request = new AbortController();
  onCleanup(() => request.abort());
  busy.value = true;
  try {
    const { data } = await api.get<ResponseBody<StationDetail>>(`/stations/${id}/details`, { signal: request.signal });
    if (!request.signal.aborted) station.value = data.data;
  } catch (cause) {
    if (request.signal.aborted) return;
    const missing = isAxiosError(cause) && cause.response?.status === 404;
    error.value = missing ? "该站点不存在或暂未公开。" : errorText(cause);
    retryable.value = !missing;
  } finally {
    if (!request.signal.aborted) busy.value = false;
  }
}, { immediate: true });
</script>

<template>
  <main class="detail">
    <div class="detail-toolbar">
      <router-link to="/" class="back-link"><van-icon name="arrow-left" aria-hidden="true" /> 返回找站</router-link>
      <van-button v-if="station" round plain size="small" icon="replay" @click="refresh++">刷新详情</van-button>
    </div>
    <p v-if="busy" class="detail-card" role="status">正在查询站点详情…</p>
    <div v-else-if="error" class="detail-card">
      <p role="alert">{{ error }}</p>
      <van-button v-if="retryable" round plain size="small" @click="refresh++">重新查询</van-button>
    </div>
    <template v-else-if="station">
      <header class="detail-card station-heading">
        <p class="eyebrow">公开营业站点</p>
        <h1>{{ station.name }}</h1>
        <p v-if="station.city" class="muted">{{ station.city }}</p>
        <dl class="facts">
          <dt>详细地址</dt><dd>{{ station.address }}</dd>
          <dt>营业时间</dt><dd>{{ station.openingHours || "未公布" }}</dd>
          <dt>联系电话</dt>
          <dd><a v-if="station.contactPhone" :href="`tel:${station.contactPhone}`">{{ station.contactPhone }}</a><span v-else>未公布</span></dd>
        </dl>
      </header>
      <section class="detail-card">
        <h2>枪位概况</h2>
        <p>{{ station.availability.deviceCount }} 台设备 · {{ station.availability.gunCount }} 把充电枪</p>
        <div class="connectors">
          <div><h3>交流（AC）</h3><p><strong>{{ station.ac.availableGunCount }}</strong> / {{ station.ac.gunCount }} 把空闲</p></div>
          <div><h3>直流（DC）</h3><p><strong>{{ station.dc.availableGunCount }}</strong> / {{ station.dc.gunCount }} 把空闲</p></div>
        </div>
        <p v-if="station.availability.maxAvailablePowerKw != null">
          空闲枪最高额定功率：{{ station.availability.maxAvailablePowerKw }} kW
        </p>
        <p class="muted">空闲状态可能变化，查询不预留枪位。</p>
      </section>
      <section class="detail-card">
        <h2>当前费率</h2>
        <PriceQuote :price="station.currentPrice" />
      </section>
    </template>
  </main>
</template>

<style scoped>
.detail {
  padding: 12px clamp(14px, 4vw, 24px);
}
.detail-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}
.back-link {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  color: var(--brand);
  text-decoration: none;
}
.detail-card {
  margin: 0 0 12px;
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: 16px;
  background: white;
  overflow-wrap: anywhere;
}
.station-heading {
  border-top: 4px solid var(--brand);
}
.detail-card h1, .detail-card h2, .detail-card h3 {
  margin: 0 0 6px;
}
.detail-card h1 { font-size: 24px; }
.detail-card h2 { font-size: 18px; }
.detail-card h3 { font-size: 14px; }
.detail-card p { margin: 6px 0; }
.eyebrow, .facts dt, .muted { color: var(--muted); font-size: 14px; }
.facts {
  display: grid;
  grid-template-columns: max-content 1fr;
  gap: 10px 14px;
  margin: 14px 0 0;
}
.facts dd { margin: 0; }
.facts a, .connectors strong { color: var(--brand); }
.connectors {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin: 10px 0;
}
.connectors > div {
  padding: 10px;
  border: 1px solid var(--line);
  border-radius: 10px;
}
.connectors strong { font-size: 20px; }
</style>
