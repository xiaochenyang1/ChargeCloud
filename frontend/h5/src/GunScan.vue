<script setup lang="ts">
import { Button as VanButton } from "vant";
import { computed, ref, watch } from "vue";
import { useRouter } from "vue-router";
import {
  ownerTokenKey,
  ownerHeaders,
  requestId,
  type Order,
  type StartRequest,
} from "./orders";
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
const router = useRouter();
const signedIn = ref(!!sessionStorage.getItem(ownerTokenKey)),
  sending = ref(false),
  startError = ref("");
const pending = ref<StartRequest | null>(null);
// 未确认的启动请求只允许原车主重试。
function pendingKey(gun: string) {
  const token = sessionStorage.getItem(ownerTokenKey);
  if (!token) return "";
  try {
    const payload = JSON.parse(
      atob(token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/")),
    );
    return `star-charge-start:${payload.sub}:${gun}`;
  } catch {
    return "";
  }
}
watch(
  () => props.token,
  (token) => {
    const saved = sessionStorage.getItem(pendingKey(token));
    pending.value = saved ? JSON.parse(saved) : null;
    startError.value = "";
  },
  { immediate: true },
);
const canStart = computed(
  () =>
    gun.value?.connectionStatus === "ONLINE" &&
    gun.value.gunStatus === "IDLE" &&
    !gun.value.maintenanceEnabled &&
    !gun.value.occupied &&
    !!gun.value.currentPrice,
);
async function start() {
  if (sending.value || (!pending.value && !canStart.value)) return;
  const token = props.token,
    key = pendingKey(token);
  if (!key) {
    signedIn.value = false;
    return;
  }
  sending.value = true;
  startError.value = "";
  try {
    if (!pending.value) {
      const { versionNo, band, electricityRate, serviceRate } =
        gun.value!.currentPrice!;
      pending.value = {
        gunToken: token,
        requestId: requestId(),
        versionNo,
        band,
        electricityRate,
        serviceRate,
      };
    }
    sessionStorage.setItem(key, JSON.stringify(pending.value));
    const { data } = await api.post<ResponseBody<Order>>(
      "/owners/orders",
      pending.value,
      { headers: ownerHeaders() },
    );
    sessionStorage.removeItem(key);
    if (props.token === token) {
      pending.value = null;
      await router.push(`/orders/${data.data.orderNo}`);
    }
  } catch (e) {
    if (props.token !== token) return;
    const status = axios.isAxiosError(e) ? e.response?.status : undefined;
    if (status === 401) {
      sessionStorage.removeItem(ownerTokenKey);
      signedIn.value = false;
    }
    if (status === 409 || status === 404 || status === 400) {
      sessionStorage.removeItem(key);
      pending.value = null;
      attempt.value++;
    }
    startError.value = errorText(e);
  } finally {
    sending.value = false;
  }
}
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
      <p v-if="gun.maintenanceEnabled" role="status">设备维护中，暂不接受新订单。</p>
      <p v-if="gun.occupied">该枪已有订单占用。</p>
      <router-link
        v-if="!signedIn && !gun.maintenanceEnabled"
        :to="{ path: '/account', query: { gun: token } }"
      >
        登录后启动充电
      </router-link>
      <van-button
        v-if="signedIn"
        class="start"
        type="primary"
        block
        :disabled="sending || (!pending && !canStart)"
        @click="start"
      >
        {{
          sending
            ? "正在提交…"
            : pending
              ? "重试上次启动请求"
              : "确认费率并启动充电"
        }}
      </van-button>
      <p
        v-if="signedIn && !canStart && !pending && !gun.occupied && !gun.maintenanceEnabled"
        class="muted"
      >
        启动需要设备在线、枪位空闲且有生效费率。
      </p>
      <van-button :disabled="sending" @click="attempt++">
        刷新状态与费率
      </van-button>
    </section>
    <section v-else-if="error">
      <p class="error" role="alert">{{ error }}</p>
      <van-button @click="attempt++">重新查询</van-button>
    </section>
    <p v-else>正在读取充电枪资料…</p>
    <p v-if="startError" class="error" role="alert">{{ startError }}</p>
    <router-link to="/orders">我的充电订单</router-link>
    ·
    <router-link :to="{ path: '/account', query: { gun: token } }">
      车主账户
    </router-link>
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
  color: var(--muted);
}
.scan dd {
  margin: 0;
  text-align: right;
  overflow-wrap: anywhere;
}
.scan a {
  color: var(--brand);
}
.scan .start {
  margin: 16px 0 12px;
}
</style>
