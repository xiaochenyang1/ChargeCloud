<script setup lang="ts">
import { Button as VanButton } from "vant";
import { computed, onMounted, onBeforeUnmount, ref } from "vue";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { ownerHeaders, ownerTokenKey, type Order } from "./orders";
interface Meter {
  orderNo: string;
  state: Order["state"];
  online: boolean;
  fresh: boolean;
  sampledAt: number | null;
  energyKwh: number | null;
  powerKw: number | null;
  voltageV: number | null;
  currentA: number | null;
  meterKwh: number | null;
  durationSeconds: number | null;
  estimatedAmount: number | null;
  priceIssue: string | null;
}
const props = defineProps<{ orderNo: string }>();
const emit = defineEmits<{ (event: "unauthorized"): void }>();
const meter = ref<Meter | null>(null),
  error = ref(""),
  busy = ref(false),
  fallback = ref(false);
const stop = new AbortController();
let socket: WebSocket | undefined,
  timer = 0,
  watchdog = 0,
  streamVersion = 0;
let closed = false;
function terminal() {
  return (
    meter.value?.state === "AWAITING_REVIEW" ||
    meter.value?.state === "PENDING_PAYMENT" ||
    meter.value?.state === "COMPLETED" ||
    meter.value?.state === "CANCELLED"
  );
}
function deny(expired: boolean) {
  closed = true;
  meter.value = null;
  clearTimeout(timer);
  clearTimeout(watchdog);
  socket?.close();
  stop.abort();
  error.value = expired ? "请重新登录车主账号。" : "该订单不可访问。";
  if (expired) emit("unauthorized");
}
async function refresh() {
  if (busy.value || closed) return;
  busy.value = true;
  const version = streamVersion;
  try {
    const { data } = await api.get<ResponseBody<Meter>>(
      `/owners/orders/${encodeURIComponent(props.orderNo)}/meter`,
      { headers: ownerHeaders(), signal: stop.signal },
    );
    if (!closed && version === streamVersion) {
      meter.value = data.data;
      error.value = "";
    }
  } catch (e) {
    if (closed) return;
    const status = axios.isAxiosError(e) ? e.response?.status : 0;
    if (status === 401 || status === 404) deny(status === 401);
    else if (version === streamVersion) error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
function retry() {
  if (closed || terminal()) return;
  fallback.value = true;
  void refresh();
  timer = window.setTimeout(connect, 4000);
}
function connect() {
  if (closed || terminal()) return;
  const url = new URL("/ws/v1/owner-meter", window.location.href);
  url.protocol = location.protocol === "https:" ? "wss:" : "ws:";
  try {
    socket = new WebSocket(url);
  } catch {
    retry();
    return;
  }
  const connection = socket;
  // A silently dropped connection may never deliver a close event.
  function watchConnection(delay: number) {
    clearTimeout(watchdog);
    watchdog = window.setTimeout(() => {
      connection.onclose = null;
      connection.onmessage = null;
      connection.onopen = null;
      connection.close();
      retry();
    }, delay);
  }
  watchConnection(6000);
  connection.onopen = () => {
    if (!closed)
      connection.send(
        JSON.stringify({
          token: sessionStorage.getItem(ownerTokenKey),
          orderNo: props.orderNo,
        }),
      );
  };
  connection.onmessage = ({ data }) => {
    if (closed) return;
    const next = JSON.parse(data) as Meter;
    if (next.orderNo !== props.orderNo) return;
    watchConnection(20000);
    streamVersion++;
    meter.value = next;
    fallback.value = false;
    error.value = "";
  };
  connection.onclose = ({ code }) => {
    clearTimeout(watchdog);
    if (closed) return;
    if (code === 4401 || code === 4404) {
      deny(code === 4401);
      return;
    }
    retry();
  };
}
const status = computed(() => {
  const m = meter.value;
  if (!m) return "正在读取计量";
  if (terminal()) return "会话已结束";
  if (!m.online) return "设备已离线";
  if (m.state === "VERIFYING") return "设备会话待核实";
  if (!m.sampledAt) return "等待首条采样";
  if (!m.fresh) return "采样待更新";
  return fallback.value ? "正在重连，已切换为定时刷新" : "设备采样中";
});
function duration(s: number | null) {
  if (s == null) return "—";
  return [Math.floor(s / 3600), Math.floor(s / 60) % 60, s % 60]
    .map((v) => String(v).padStart(2, "0"))
    .join(":");
}
onMounted(() => {
  void refresh();
  connect();
});
onBeforeUnmount(() => {
  closed = true;
  stop.abort();
  clearTimeout(timer);
  clearTimeout(watchdog);
  socket?.close();
});
</script>
<template>
  <div class="meter">
    <header>
      <h3>充电计量</h3>
      <van-button :disabled="busy || closed" @click="refresh">
        刷新计量
      </van-button>
    </header>
    <p class="status" role="status">{{ status }}</p>
    <div v-if="meter?.sampledAt != null" class="metrics">
      <div>
        <span>{{ terminal() ? "末次采样电量" : "已充电量" }}</span>
        <strong>
          {{ meter.energyKwh?.toFixed(3) }}
          <small>kWh</small>
        </strong>
      </div>
      <div>
        <span>采样功率</span>
        <strong>
          {{ meter.powerKw }}
          <small>kW</small>
        </strong>
      </div>
      <div>
        <span>{{ terminal() ? "末次采样预估费用" : "预估费用" }}</span>
        <strong>
          {{
            meter.estimatedAmount == null
              ? "待核对"
              : "¥" + meter.estimatedAmount.toFixed(2)
          }}
        </strong>
      </div>
    </div>
    <p v-if="meter?.priceIssue" class="notice">
      {{
        meter.priceIssue === "METER_ROLLBACK"
          ? "设备电表读数曾回退，预估费用待核对。"
          : "缺少费率切换时的电表读数，预估费用待核对。"
      }}
    </p>
    <dl v-if="meter?.sampledAt != null">
      <dt>电压 / 电流</dt>
      <dd>{{ meter.voltageV }} V / {{ meter.currentA }} A</dd>
      <dt>累计电表读数</dt>
      <dd>{{ meter.meterKwh?.toFixed(3) }} kWh</dd>
      <dt>已充时长</dt>
      <dd>{{ duration(meter.durationSeconds) }}</dd>
      <dt>采样时间</dt>
      <dd>{{ new Date(meter.sampledAt).toLocaleString() }}</dd>
    </dl>
    <p v-else-if="meter && terminal()">此订单尚无计量采样记录。</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
  </div>
</template>
<style scoped>
.meter {
  margin: 18px 0 22px;
  padding: 16px;
  border-radius: 10px;
  background: var(--surface);
}
.meter header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.meter h3,
.metrics strong {
  margin: 0;
}
.status,
.metrics span,
.meter dt {
  font-size: 13px;
  color: var(--muted);
}
.metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(90px, 1fr));
  gap: 12px;
}
.metrics span,
.metrics strong {
  display: block;
}
.metrics strong {
  font-size: 20px;
  color: var(--ink);
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.metrics small {
  font-size: 12px;
}
.meter dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 6px 10px;
  margin: 14px 0 0;
  font-size: 14px;
}
.meter dd {
  margin: 0;
  text-align: right;
}
.notice {
  color: #814904;
}
</style>
