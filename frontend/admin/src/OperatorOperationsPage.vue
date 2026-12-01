<script setup lang="ts">
import { ElButton } from "element-plus";
import axios from "axios";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

const metrics = {
  NET_AMOUNT: "净收款", PAID_AMOUNT: "本地实收", ENERGY_KWH: "已出账电量",
  CREATED_ORDERS: "创建订单数", ALARMS: "新发告警数",
};
type Metric = keyof typeof metrics;
interface Figures {
  createdOrders: number;
  billedOrders: number;
  energyKwh: string;
  paidAmount: string;
  refundedAmount: string;
  netAmount: string;
  alarms: number;
  faultAlarms: number;
}
interface Report {
  tenantId: string;
  operatorName: string;
  from: string;
  to: string;
  metric: Metric;
  limit: number;
  stationCount: number;
  total: Figures;
  ranking: (Figures & { stationId: string; stationName: string; rank: number })[];
}

const props = defineProps<{ tenantId: string }>();
const base = `/admin/operators/${encodeURIComponent(props.tenantId)}/operations`;
const beijing = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" });
const to = ref(beijing.format(Date.now()));
const from = ref(new Date(Date.parse(`${to.value}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10));
const metric = ref<Metric>("NET_AMOUNT"), limit = ref<number | string>(20);
const report = ref<Report | null>(null);
const error = ref(""), loading = ref(false), exporting = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;

const columns = [
  ["createdOrders", "创建订单数"], ["billedOrders", "已出账会话数"], ["energyKwh", "已出账电量（kWh）"],
  ["paidAmount", "本地实收（元）"], ["refundedAmount", "成功退款（元）"], ["netAmount", "净收款（元）"],
  ["alarms", "新发告警数"], ["faultAlarms", "其中故障告警数"],
] as const;

async function load() {
  if (loading.value || exporting.value) return;
  const span = (Date.parse(to.value) - Date.parse(from.value)) / 86400000;
  if (!(span >= 0 && span < 31)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }
  const count = Number(limit.value);
  if (!Number.isInteger(count) || count < 1 || count > 100) {
    error.value = "排行条数须为 1 至 100 的整数。";
    return;
  }
  const signal = (request = new AbortController()).signal;
  const params = { from: from.value, to: to.value, metric: metric.value, limit: count };
  error.value = "";
  report.value = null;
  loading.value = true;
  try {
    const { data } = await api.get<ResponseBody<Report>>(base, { params, signal });
    if (!signal.aborted) report.value = data.data;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) loading.value = false;
  }
}

async function exportReport() {
  if (!report.value || loading.value || exporting.value) return;
  const { from, to, tenantId, metric, limit } = report.value;
  const signal = (download = new AbortController()).signal;
  error.value = "";
  exporting.value = true;
  try {
    const { data } = await api.get<Blob>(`${base}/export`, { params: { from, to, metric, limit }, responseType: "blob", signal });
    if (signal.aborted) return;
    const url = URL.createObjectURL(data);
    const link = document.createElement("a");
    link.href = url;
    link.download = `多站运营统计-${tenantId}-${from}-${to}.xlsx`;
    link.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  } catch (cause) {
    if (signal.aborted) return;
    let message = errorText(cause);
    if (axios.isAxiosError(cause) && cause.response?.data instanceof Blob) {
      try {
        const body = JSON.parse(await cause.response.data.text());
        if (typeof body.message === "string") message = body.message;
      } catch {
        message = errorText(cause);
      }
    }
    if (!signal.aborted) error.value = message;
  } finally {
    if (!signal.aborted) exporting.value = false;
  }
}

onMounted(load);
onBeforeUnmount(() => {
  request?.abort();
  download?.abort();
});
</script>

<template>
  <main class="workspace">
    <h1>多站运营统计<span v-if="report"> · {{ report.operatorName }}</span></h1>
    <form class="range-form" aria-label="运营统计筛选" @submit.prevent="load">
      <label>起始日期 <input v-model="from" type="date" required :disabled="loading || exporting" /></label>
      <label>结束日期 <input v-model="to" type="date" required :disabled="loading || exporting" /></label>
      <label>排行指标
        <select v-model="metric" :disabled="loading || exporting">
          <option v-for="(label, key) in metrics" :key="key" :value="key">{{ label }}</option>
        </select>
      </label>
      <label>排行条数 <input v-model="limit" type="number" min="1" max="100" step="1" required :disabled="loading || exporting" /></label>
      <el-button native-type="submit" type="primary" :disabled="loading || exporting">查询</el-button>
      <el-button :disabled="!report || loading || exporting" @click="exportReport">{{ exporting ? '正在导出…' : '导出当前报表 Excel' }}</el-button>
    </form>
    <p>按北京时间统计，含起止日，最多 31 天。实收与退款按本地入账日，不含会员流水，也不替代渠道对账。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取运营统计…</p>
    <template v-if="report">
      <section class="panel">
        <h2>全部站点汇总 · {{ report.from }} 至 {{ report.to }}</h2>
        <p>共 {{ report.stationCount }} 个站点，包含未发布与零活动站点，不受排行条数限制。</p>
        <dl class="figures">
          <div v-for="[key, label] in columns" :key="key">
            <dt>{{ label }}</dt><dd>{{ report.total[key] }}</dd>
          </div>
        </dl>
      </section>
      <section class="panel">
        <h2>站点排行 · {{ metrics[report.metric] }}</h2>
        <p v-if="!report.ranking.length">暂无站点。</p>
        <template v-else>
          <p>展示 {{ report.ranking.length }} 个站点，同值按站点编号升序。</p>
          <div class="table-scroll" tabindex="0" aria-label="站点排行表">
            <table>
              <thead><tr><th scope="col">排名</th><th scope="col">站点</th><th v-for="[key, label] in columns" :key="key" scope="col">{{ label }}</th></tr></thead>
              <tbody><tr v-for="station in report.ranking" :key="station.stationId">
                <td>{{ station.rank }}</td>
                <th scope="row"><router-link :to="`/stations/${station.stationId}/operations`">{{ station.stationName }}</router-link></th>
                <td v-for="[key] in columns" :key="key">{{ station[key] }}</td>
              </tr></tbody>
            </table>
          </div>
        </template>
      </section>
    </template>
  </main>
</template>

<style scoped>
.range-form { display: flex; gap: 0.7rem; flex-wrap: wrap; align-items: center; }
.range-form label { display: flex; gap: 0.35rem; align-items: center; }
.range-form input[type="number"] { width: 4.5rem; }
.figures { display: grid; grid-template-columns: repeat(auto-fit, minmax(9rem, 1fr)); gap: 0.8rem; }
.figures dd { margin: 0.2rem 0 0; font-size: 1.25rem; font-weight: 600; overflow-wrap: anywhere; }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: 0.6rem; text-align: right; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
th:nth-child(2) { text-align: left; }
</style>
