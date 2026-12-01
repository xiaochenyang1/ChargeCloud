<script setup lang="ts">
import { ElButton } from "element-plus";
import axios from "axios";
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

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
  stationId: string;
  stationName: string;
  from: string;
  to: string;
  total: Figures;
  days: (Figures & { day: string })[];
}

const props = defineProps<{ stationId: string }>();
const base = `/admin/stations/${encodeURIComponent(props.stationId)}/operations`;
const beijing = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" });
const to = ref(beijing.format(Date.now()));
const from = ref(new Date(Date.parse(`${to.value}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10));
const report = ref<Report | null>(null);
const error = ref(""), loading = ref(false), exporting = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;

const columns = [
  ["createdOrders", "创建订单数"], ["billedOrders", "已出账会话数"], ["energyKwh", "已出账电量（kWh）"],
  ["paidAmount", "本地实收（元）"], ["refundedAmount", "成功退款（元）"], ["netAmount", "净收款（元）"],
  ["alarms", "新发告警数"], ["faultAlarms", "其中故障告警数"],
] as const;
const trendChoices = { createdOrders: "创建订单数", billedOrders: "已出账会话数", alarms: "新发告警数", faultAlarms: "故障告警数" };
const trendMetric = ref<keyof typeof trendChoices>("createdOrders");
const peak = computed(() => Math.max(1, ...(report.value?.days.map(day => day[trendMetric.value]) ?? [])));

async function load() {
  if (loading.value || exporting.value) return;
  const span = (Date.parse(to.value) - Date.parse(from.value)) / 86400000;
  if (!(span >= 0 && span < 31)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }
  const signal = (request = new AbortController()).signal;
  error.value = "";
  report.value = null;
  loading.value = true;
  try {
    const { data } = await api.get<ResponseBody<Report>>(base, { params: { from: from.value, to: to.value }, signal });
    if (!signal.aborted) report.value = data.data;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) loading.value = false;
  }
}

async function exportReport() {
  if (!report.value || loading.value || exporting.value) return;
  const { from, to, stationId } = report.value;
  const signal = (download = new AbortController()).signal;
  error.value = "";
  exporting.value = true;
  try {
    const { data } = await api.get<Blob>(`${base}/export`, { params: { from, to }, responseType: "blob", signal });
    if (signal.aborted) return;
    const url = URL.createObjectURL(data);
    const link = document.createElement("a");
    link.href = url;
    link.download = `站点运营统计-${stationId}-${from}-${to}.xlsx`;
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
    <h1>站点运营统计<span v-if="report"> · {{ report.stationName }}</span></h1>
    <form class="range-form" aria-label="统计日期范围" @submit.prevent="load">
      <label>起始日期 <input v-model="from" type="date" required :disabled="loading || exporting" /></label>
      <label>结束日期 <input v-model="to" type="date" required :disabled="loading || exporting" /></label>
      <el-button native-type="submit" type="primary" :disabled="loading || exporting">查询</el-button>
      <el-button :disabled="!report || loading || exporting" @click="exportReport">{{ exporting ? '正在导出…' : '导出本区间 Excel' }}</el-button>
    </form>
    <p>按北京时间统计，含起止日，最多 31 天。实收与退款按本地入账日，不含会员流水，也不替代渠道对账。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取运营统计…</p>
    <template v-if="report">
      <section class="panel">
        <h2>区间汇总 · {{ report.from }} 至 {{ report.to }}</h2>
        <dl class="figures">
          <div v-for="[key, label] in columns" :key="key">
            <dt>{{ label }}</dt><dd>{{ report.total[key] }}</dd>
          </div>
        </dl>
        <p>创建订单包含未启动、未结算及取消的订单；已出账会话按结束日统计整单电量。故障告警是枪故障及故障停充的记录数，不是故障设备数。</p>
      </section>
      <section class="panel">
        <h2>每日趋势</h2>
        <label>趋势指标
          <select v-model="trendMetric">
            <option v-for="(label, key) in trendChoices" :key="key" :value="key">{{ label }}</option>
          </select>
        </label>
        <ol class="trend" :aria-label="trendChoices[trendMetric] + '每日趋势'">
          <li v-for="day in report.days" :key="day.day" :title="`${day.day}：${day[trendMetric]}`">
            <time :datetime="day.day">{{ day.day.slice(5) }}</time>
            <span class="bar" aria-hidden="true"><span :style="{ width: `${100 * day[trendMetric] / peak}%` }"></span></span>
            <span>{{ day[trendMetric] }}</span>
          </li>
        </ol>
      </section>
      <section class="panel">
        <h2>每日明细</h2>
        <div class="table-scroll" tabindex="0" aria-label="每日明细表">
          <table>
            <thead><tr><th scope="col">日期</th><th v-for="[key, label] in columns" :key="key" scope="col">{{ label }}</th></tr></thead>
            <tbody><tr v-for="day in report.days" :key="day.day">
              <th scope="row">{{ day.day }}</th><td v-for="[key] in columns" :key="key">{{ day[key] }}</td>
            </tr></tbody>
          </table>
        </div>
      </section>
    </template>
  </main>
</template>

<style scoped>
.range-form { display: flex; gap: 0.7rem; flex-wrap: wrap; align-items: center; }
.range-form label { display: flex; gap: 0.35rem; align-items: center; }
.figures { display: grid; grid-template-columns: repeat(auto-fit, minmax(9rem, 1fr)); gap: 0.8rem; }
.figures dd { margin: 0.2rem 0 0; font-size: 1.25rem; font-weight: 600; overflow-wrap: anywhere; }
.trend { padding: 0; list-style: none; font-variant-numeric: tabular-nums; }
.trend li { display: grid; grid-template-columns: 3.3rem minmax(1rem, 1fr) 4rem; align-items: center; gap: 0.55rem; margin-block: 0.45rem; }
.bar { display: block; background: var(--el-fill-color-light); border-radius: 0.25rem; }
.bar span { display: block; height: 0.65rem; border-radius: inherit; background: var(--el-color-primary); }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: 0.6rem; text-align: right; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
th:first-child { text-align: left; }
</style>
