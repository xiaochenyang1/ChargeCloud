<script setup lang="ts">
import { ElButton } from "element-plus";
import axios from "axios";
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

const labels = { PEAK: "峰", FLAT: "平", VALLEY: "谷", OTHER: "未分类" };
type Band = keyof typeof labels;
interface Figures {
  segmentCount: number;
  energyKwh: string;
  electricityAmount: string;
  serviceAmount: string;
  grossAmount: string;
}
type BandFigures = Figures & { band: Band };
interface Report {
  stationId: string;
  stationName: string;
  from: string;
  to: string;
  total: Figures;
  bands: BandFigures[];
  days: { day: string; bands: BandFigures[] }[];
}

const props = defineProps<{ stationId: string }>();
const base = `/admin/stations/${encodeURIComponent(props.stationId)}/tariff-analysis`;
const beijing = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" });
const to = ref(beijing.format(Date.now()));
const from = ref(new Date(Date.parse(`${to.value}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10));
const report = ref<Report | null>(null);
const error = ref(""), loading = ref(false), exporting = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;

const columns = [
  ["segmentCount", "分段数"], ["energyKwh", "电量（kWh）"], ["electricityAmount", "电费（元）"],
  ["serviceAmount", "服务费（元）"], ["grossAmount", "分段原金额合计（元）"],
] as const;
const chartLabels = { energyKwh: "电量（kWh）", grossAmount: "分段原金额（元）" };
const chartMetric = ref<keyof typeof chartLabels>("energyKwh");
const dailyBand = ref<Band>("PEAK");
const chartMax = computed(() => Math.max(0, ...(report.value?.bands.map(row => Number(row[chartMetric.value])) ?? [])));
const dailyRows = computed(() => report.value?.days.flatMap(day => day.bands
  .filter(row => row.band === dailyBand.value).map(row => ({ ...row, day: day.day }))) ?? []);

async function load() {
  if (loading.value || exporting.value) return;
  const span = (Date.parse(to.value) - Date.parse(from.value)) / 86400000;
  if (!(span >= 0 && span < 31)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }
  const signal = (request = new AbortController()).signal;
  const params = { from: from.value, to: to.value };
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
    link.download = `站点峰谷时段分析-${stationId}-${from}-${to}.xlsx`;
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
    <h1>峰谷时段分析<span v-if="report"> · {{ report.stationName }}</span></h1>
    <form class="range-form" aria-label="会话结束日期范围" @submit.prevent="load">
      <label>起始日期 <input v-model="from" type="date" required :disabled="loading || exporting" /></label>
      <label>结束日期 <input v-model="to" type="date" required :disabled="loading || exporting" /></label>
      <el-button native-type="submit" type="primary" :disabled="loading || exporting">查询</el-button>
      <el-button :disabled="!report || loading || exporting" @click="exportReport">{{ exporting ? '正在导出…' : '导出当前报表 Excel' }}</el-button>
    </form>
    <p>按北京时间会话结束日归集（含起止日，最多 31 天）。跨日会话不按自然日估算拆分，只统计已出账的历史分段。</p>
    <p>分段原金额未按单舍入，不含优惠、停车费、支付和退款，不等于账单应付或实收。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取峰谷时段分析…</p>
    <template v-if="report">
      <section class="panel">
        <h2>时段汇总 · {{ report.from }} 至 {{ report.to }}</h2>
        <p v-if="!report.total.segmentCount">该区间无已出账分段。</p>
        <label>图表指标
          <select v-model="chartMetric">
            <option v-for="(label, key) in chartLabels" :key="key" :value="key">{{ label }}</option>
          </select>
        </label>
        <ul class="bars" :aria-label="'各时段' + chartLabels[chartMetric]">
          <li v-for="row in report.bands" :key="row.band">
            <span>{{ labels[row.band] }}</span>
            <span class="bar" aria-hidden="true"><span :style="{ width: `${chartMax ? 100 * Number(row[chartMetric]) / chartMax : 0}%` }"></span></span>
            <span>{{ row[chartMetric] }}</span>
          </li>
        </ul>
        <div class="table-scroll" tabindex="0" aria-label="时段汇总表">
          <table>
            <thead><tr><th scope="col">时段</th><th v-for="[key, label] in columns" :key="key" scope="col">{{ label }}</th></tr></thead>
            <tbody><tr v-for="row in report.bands" :key="row.band">
              <th scope="row">{{ labels[row.band] }}</th><td v-for="[key] in columns" :key="key">{{ row[key] }}</td>
            </tr></tbody>
            <tfoot><tr><th scope="row">合计</th><td v-for="[key] in columns" :key="key">{{ report.total[key] }}</td></tr></tfoot>
          </table>
        </div>
      </section>
      <section class="panel">
        <h2>每日时段明细</h2>
        <label>明细时段
          <select v-model="dailyBand">
            <option v-for="(label, key) in labels" :key="key" :value="key">{{ label }}</option>
          </select>
        </label>
        <div class="table-scroll" tabindex="0" aria-label="每日时段明细表">
          <table>
            <thead><tr><th scope="col">会话结束日</th><th v-for="[key, label] in columns" :key="key" scope="col">{{ label }}</th></tr></thead>
            <tbody><tr v-for="row in dailyRows" :key="row.day">
              <th scope="row">{{ row.day }}</th><td v-for="[key] in columns" :key="key">{{ row[key] }}</td>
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
.bars { list-style: none; padding: 0; font-variant-numeric: tabular-nums; }
.bars li { display: grid; grid-template-columns: 3.4rem minmax(1rem, 1fr) clamp(6rem, 35%, 13rem); align-items: center; gap: 0.55rem; margin-block: 0.45rem; }
.bars li > :last-child { overflow-wrap: anywhere; text-align: right; }
.bar { display: block; height: 0.65rem; border-radius: 0.25rem; background: var(--el-fill-color-light); }
.bar span { display: block; height: 100%; border-radius: inherit; background: var(--el-color-primary); }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: 0.6rem; text-align: right; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
th:first-child { text-align: left; }
tfoot { font-weight: 600; }
</style>
