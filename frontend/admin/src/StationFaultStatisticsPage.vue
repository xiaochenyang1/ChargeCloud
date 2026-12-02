<script setup lang="ts">
import { ElButton } from "element-plus";
import axios from "axios";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { alarmKinds } from "./alarmKinds";

const labels = { openedAlarms: "告警发生", recoveredAlarms: "设备或枪恢复", verifiedTimeouts: "启停超时核实", acceptedTickets: "工单验收通过" };
type Metric = keyof typeof labels;
type Figures = Record<Metric, number>;
interface Report {
  stationId: string;
  stationName: string;
  from: string;
  to: string;
  total: Figures;
  kinds: (Figures & { kind: keyof typeof alarmKinds })[];
  days: (Figures & { day: string })[];
}

const props = defineProps<{ stationId: string }>();
const base = computed(() => `/admin/stations/${encodeURIComponent(props.stationId)}/fault-statistics`);
const to = ref(new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(Date.now()));
const from = ref(new Date(Date.parse(`${to.value}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10));
const report = ref<Report | null>(null);
const error = ref(""), loading = ref(false), exporting = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;
const metric = ref<Metric>("openedAlarms");
const chartMax = computed(() => Math.max(0, ...(report.value?.days.map(row => row[metric.value]) ?? [])));
const empty = computed(() => report.value && Object.values(report.value.total).every(count => count === 0));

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
    const { data } = await api.get<ResponseBody<Report>>(base.value, { params: { from: from.value, to: to.value }, signal });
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
    const { data } = await api.get<Blob>(`${base.value}/export`, { params: { from, to }, responseType: "blob", signal });
    if (signal.aborted) return;
    const url = URL.createObjectURL(data);
    const link = document.createElement("a");
    link.href = url;
    link.download = `站点设备故障统计-${stationId}-${from}-${to}.xlsx`;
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

function cancelRequests() {
  request?.abort();
  download?.abort();
}

watch(() => props.stationId, () => {
  cancelRequests();
  report.value = null;
  loading.value = exporting.value = false;
  void load();
}, { immediate: true });
onBeforeUnmount(cancelRequests);
</script>

<template>
  <main class="workspace">
    <h1>设备故障统计<span v-if="report"> · {{ report.stationName }}</span></h1>
    <form class="range-form" aria-label="设备故障统计日期范围" @submit.prevent="load">
      <label>起始日期 <input v-model="from" type="date" required :disabled="loading || exporting" /></label>
      <label>结束日期 <input v-model="to" type="date" required :disabled="loading || exporting" /></label>
      <el-button native-type="submit" type="primary" :disabled="loading || exporting">查询</el-button>
      <el-button :disabled="!report || loading || exporting" @click="exportReport">{{ exporting ? '正在导出…' : '导出当前报表 Excel' }}</el-button>
    </form>
    <p>按北京时间统计，含起止日，最多 31 天。告警发生、设备或枪恢复、启停超时核实和工单验收各按自己的记录日期计数，可对应区间前发生的告警。</p>
    <p>人工关闭告警、核实超时或验收工单都不等于设备恢复；告警数不是故障设备台数。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取设备故障统计…</p>
    <section v-if="report" class="panel">
      <h2>区间汇总 · {{ report.from }} 至 {{ report.to }}</h2>
      <p v-if="empty">该区间没有相关事件。</p>
      <dl class="totals">
        <div v-for="(label, key) in labels" :key="key"><dt>{{ label }}</dt><dd>{{ report.total[key] }}</dd></div>
      </dl>
      <h2>按告警类型</h2>
      <div class="table-scroll" tabindex="0" aria-label="按告警类型汇总">
        <table>
          <thead><tr><th scope="col">告警类型</th><th v-for="label in labels" :key="label" scope="col">{{ label }}</th></tr></thead>
          <tbody><tr v-for="kind in report.kinds" :key="kind.kind">
            <th scope="row">{{ alarmKinds[kind.kind] }}</th><td v-for="(_, key) in labels" :key="key">{{ kind[key] }}</td>
          </tr></tbody>
        </table>
      </div>
      <h2>每日趋势</h2>
      <label>图表指标
        <select v-model="metric"><option v-for="(label, key) in labels" :key="key" :value="key">{{ label }}</option></select>
      </label>
      <ul class="bars" :aria-label="'每日' + labels[metric]">
        <li v-for="day in report.days" :key="day.day">
          <time :datetime="day.day">{{ day.day }}</time>
          <span class="bar" aria-hidden="true"><span :style="{ width: `${chartMax ? 100 * day[metric] / chartMax : 0}%` }"></span></span>
          <span>{{ day[metric] }}</span>
        </li>
      </ul>
      <div class="table-scroll" tabindex="0" aria-label="设备故障每日明细">
        <table>
          <thead><tr><th scope="col">日期</th><th v-for="label in labels" :key="label" scope="col">{{ label }}</th></tr></thead>
          <tbody><tr v-for="day in report.days" :key="day.day">
            <th scope="row">{{ day.day }}</th><td v-for="(_, key) in labels" :key="key">{{ day[key] }}</td>
          </tr></tbody>
        </table>
      </div>
    </section>
  </main>
</template>

<style scoped>
.range-form { display: flex; gap: 0.7rem; flex-wrap: wrap; align-items: center; }
.range-form label { display: flex; gap: 0.35rem; align-items: center; }
.totals { display: grid; grid-template-columns: repeat(auto-fit, minmax(8rem, 1fr)); gap: 0.7rem; }
.totals > div { background: var(--el-fill-color-light); border-radius: 0.5rem; padding: 0.7rem; }
dd { margin: 0.25rem 0 0; font-size: 1.25rem; font-weight: 600; }
.bars { padding: 0; list-style: none; font-variant-numeric: tabular-nums; }
.bars li { display: grid; grid-template-columns: 6.4rem minmax(1rem, 1fr) clamp(4rem, 26%, 8rem); gap: 0.5rem; align-items: center; margin-block: 0.5rem; }
.bars li > :last-child { text-align: right; overflow-wrap: anywhere; }
.bar { background: var(--el-fill-color-light); border-radius: 0.25rem; }
.bar span { display: block; height: 0.65rem; border-radius: inherit; background: var(--el-color-primary); }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: 0.6rem; text-align: right; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
th:first-child { text-align: left; }
</style>
