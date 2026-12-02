<script setup lang="ts">
import axios from "axios";
import { ElButton } from "element-plus";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type AdminStation, type Page, type ResponseBody } from "../../shared/api";
import { operationsRange, validOperationsRange } from "./operationsRange";

const base = "/admin/orders";
const orderStates: Record<string, string> = {
  PENDING_START: "待启动", VERIFYING: "待核实", CHARGING: "充电中", STOPPING: "停止中",
  CANCELLED: "已取消", AWAITING_REVIEW: "待核账", PENDING_PAYMENT: "待支付", COMPLETED: "已完成",
};
const paymentStates: Record<string, string> = {
  UNBILLED: "未出账", FREE: "无需付款", UNPAID: "未付款", PENDING: "渠道待确认", PAID: "已入账",
};
interface Order {
  id: string; orderNo: string; stationId: string; stationName: string; ownerId: string; deviceCode: string; gunNo: string;
  state: string; paymentState: string; createdAt: number; startedAt: number | null; endedAt: number | null;
  billNo: string | null; energyKwh: string | null; payable: string | null; paidAmount: string | null;
}
interface OrderPage { items: Order[]; nextBeforeId: string | null }

const props = defineProps<{ from?: unknown; to?: unknown; stationId?: string }>();
const dateTime = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai", dateStyle: "short", timeStyle: "medium" });
const filters = ref({
  ...operationsRange(props.from, props.to), stationId: props.stationId ?? "", orderNo: "", ownerId: "", state: "", paymentState: "",
});
const result = ref<OrderPage | null>(null), applied = ref<typeof filters.value | null>(null);
const stations = ref<AdminStation[]>([]), nextStation = ref<string | null>("0");
const selected = ref<Order | null>(null), error = ref(""), stationError = ref("");
const busy = ref(false), loadingStations = ref(false);
const lifecycle = new AbortController();
const signal = lifecycle.signal;
const time = (value: number | null) => value === null ? "—" : dateTime.format(value);

async function loadStations() {
  if (loadingStations.value || nextStation.value === null) return;
  loadingStations.value = true;
  stationError.value = "";
  try {
    const { data } = await api.get<ResponseBody<Page<AdminStation>>>("/admin/stations", {
      params: { afterId: nextStation.value, size: 100 }, signal,
    });
    if (signal.aborted) return;
    stations.value.push(...data.data.items);
    nextStation.value = data.data.nextAfterId;
  } catch (cause) {
    if (!signal.aborted) stationError.value = errorText(cause);
  } finally {
    if (!signal.aborted) loadingStations.value = false;
  }
}

function queryParams(values: typeof filters.value) {
  return Object.fromEntries(Object.entries(values).filter(([, value]) => value !== ""));
}

async function load(more = false) {
  if (busy.value || (more && (!applied.value || !result.value?.nextBeforeId))) return;
  const values = more ? applied.value! : { ...filters.value, orderNo: filters.value.orderNo.trim().toLowerCase(), ownerId: filters.value.ownerId.trim() };
  error.value = "";
  selected.value = null;
  if (!more) {
    result.value = null;
    applied.value = null;
  }
  if (!validOperationsRange(values)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }
  busy.value = true;
  try {
    const { data } = await api.get<ResponseBody<OrderPage>>(base, {
      params: { ...queryParams(values), beforeId: more ? result.value?.nextBeforeId : undefined }, signal,
    });
    if (signal.aborted) return;
    result.value = { ...data.data, items: more ? [...(result.value?.items ?? []), ...data.data.items] : data.data.items };
    applied.value = values;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}

async function detail(orderNo: string) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  selected.value = null;
  try {
    const { data } = await api.get<ResponseBody<Order>>(`${base}/${encodeURIComponent(orderNo)}`, { signal });
    if (!signal.aborted) selected.value = data.data;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}

async function exportOrders() {
  if (busy.value || !applied.value) return;
  const values = applied.value;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<Blob>(`${base}/export`, { params: queryParams(values), responseType: "blob", signal });
    if (signal.aborted) return;
    const url = URL.createObjectURL(data);
    const link = document.createElement("a");
    link.href = url;
    link.download = `充电订单-${values.from}-${values.to}.xlsx`;
    link.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  } catch (cause) {
    if (signal.aborted) return;
    let message = errorText(cause);
    if (axios.isAxiosError(cause) && cause.response?.data instanceof Blob) {
      try {
        const body = JSON.parse(await cause.response.data.text());
        if (typeof body.message === "string") message = body.message;
      } catch { /* 非 JSON 响应沿用请求错误。 */ }
    }
    if (!signal.aborted) error.value = message;
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}

onMounted(() => { void loadStations(); void load(); });
onBeforeUnmount(() => lifecycle.abort());
</script>

<template>
  <main class="workspace">
    <div class="heading"><h1>充电订单</h1><router-link class="action" to="/">返回站点管理</router-link></div>
    <section class="panel">
      <p>按北京时间的创建日期查询，最多 31 天；只显示获授权站点。实收未扣退款。</p>
      <form class="filters" @submit.prevent="load()">
        <label>开始日期<input v-model="filters.from" type="date" required /></label>
        <label>结束日期<input v-model="filters.to" type="date" required /></label>
        <label>站点<select v-model="filters.stationId">
          <option value="">全部授权站点</option>
          <option v-if="props.stationId && !stations.some(station => station.id === props.stationId)" :value="props.stationId">
            站点编号 {{ props.stationId }}
          </option>
          <option v-for="station in stations" :key="station.id" :value="station.id">{{ station.name }}（{{ station.id }}）</option>
        </select></label>
        <el-button v-if="nextStation !== null && (stations.length || stationError)" :loading="loadingStations" @click="loadStations">加载更多站点</el-button>
        <label>订单号<input v-model="filters.orderNo" type="text" maxlength="36" placeholder="完整订单号" /></label>
        <label>车主编号<input v-model="filters.ownerId" type="text" inputmode="numeric" maxlength="19" /></label>
        <label>订单状态<select v-model="filters.state"><option value="">全部</option>
          <option v-for="(label, key) in orderStates" :key="key" :value="key">{{ label }}</option>
        </select></label>
        <label>支付状态<select v-model="filters.paymentState"><option value="">全部</option>
          <option v-for="(label, key) in paymentStates" :key="key" :value="key">{{ label }}</option>
        </select></label>
        <el-button native-type="submit" type="primary" :disabled="busy">查询</el-button>
        <el-button :disabled="busy || !applied" @click="exportOrders">导出本次查询 Excel</el-button>
      </form>
      <p v-if="stationError" role="alert" class="error">站点列表：{{ stationError }}</p>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
      <p v-if="busy" role="status">处理中…</p>
    </section>
    <section v-if="selected" class="panel" aria-label="订单详情">
      <div class="heading"><h2>订单详情</h2><el-button @click="selected = null">关闭详情</el-button></div>
      <p>{{ selected.orderNo }} · {{ selected.stationName }}（{{ selected.stationId }}） · 车主 {{ selected.ownerId }}</p>
      <p>设备 {{ selected.deviceCode }} / 枪 {{ selected.gunNo }} · {{ orderStates[selected.state] ?? selected.state }} · {{ paymentStates[selected.paymentState] }}</p>
      <p>创建 {{ time(selected.createdAt) }} · 启动 {{ time(selected.startedAt) }} · 结束 {{ time(selected.endedAt) }}</p>
      <p>账单 {{ selected.billNo ?? "—" }} · 电量 {{ selected.energyKwh ?? "—" }} kWh · 应付 {{ selected.payable ?? "—" }} 元 · 实收 {{ selected.paidAmount ?? "—" }} 元</p>
    </section>
    <section v-if="result" class="panel">
      <p v-if="!result.items.length">没有符合条件的订单。</p>
      <div v-else class="table-scroll"><table>
        <thead><tr><th>订单号</th><th>站点</th><th>车主编号</th><th>订单状态</th><th>支付状态</th><th>创建时间</th><th>应付（元）</th><th>操作</th></tr></thead>
        <tbody><tr v-for="item in result.items" :key="item.id">
          <td>{{ item.orderNo }}</td><td>{{ item.stationName }}（{{ item.stationId }}）</td><td>{{ item.ownerId }}</td>
          <td>{{ orderStates[item.state] ?? item.state }}</td><td>{{ paymentStates[item.paymentState] }}</td>
          <td>{{ time(item.createdAt) }}</td><td>{{ item.payable ?? "—" }}</td>
          <td><el-button :disabled="busy" @click="detail(item.orderNo)">查看详情</el-button></td>
        </tr></tbody>
      </table></div>
      <el-button v-if="result.nextBeforeId" :disabled="busy" @click="load(true)">加载更多订单</el-button>
    </section>
  </main>
</template>

<style scoped>
.filters { display: flex; flex-wrap: wrap; align-items: end; gap: 0.75rem; }
.filters label { display: grid; gap: 0.35rem; }
.filters input, .filters select { min-height: 2rem; max-width: min(20rem, 80vw); }
.table-scroll { overflow: auto; }
table { width: 100%; border-collapse: collapse; }
th, td { padding: 0.5rem; text-align: left; border-bottom: 1px solid var(--el-border-color-light); white-space: nowrap; }
</style>
