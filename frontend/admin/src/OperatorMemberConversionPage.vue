<script setup lang="ts">
import { ElButton } from "element-plus";
import axios from "axios";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

interface Figures {
  firstPaidMembers: number;
  renewalOrders: number;
  eligibleChargingOwners: number;
  convertedChargingOwners: number;
  conversionPercent: string | null;
}
interface Report {
  tenantId: string;
  operatorName: string;
  from: string;
  to: string;
  total: Figures;
  days: (Figures & { day: string })[];
}

const props = defineProps<{ tenantId: string }>();
const base = computed(() => `/admin/operators/${encodeURIComponent(props.tenantId)}/member-conversion`);
const beijing = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" });
const to = ref(beijing.format(Date.now()));
const from = ref(new Date(Date.parse(`${to.value}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10));
const report = ref<Report | null>(null);
const error = ref(""), loading = ref(false), exporting = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;
const chartLabels = { firstPaidMembers: "首次付费人数", renewalOrders: "续费单数",
  eligibleChargingOwners: "可转化充电车主", convertedChargingOwners: "截至期末已转化", conversionPercent: "转化率" };
const metric = ref<keyof Figures>("firstPaidMembers");
const chartMax = computed(() => metric.value === "conversionPercent" ? 100
  : Math.max(0, ...(report.value?.days.map(day => Number(day[metric.value])) ?? [])));
const display = (row: Figures, key: keyof Figures) => key === "conversionPercent"
  ? (row[key] === null ? "—" : `${row[key]}%`) : row[key];

async function load() {
  if (loading.value || exporting.value) return;
  const span = (Date.parse(to.value) - Date.parse(from.value)) / 86400000;
  if (!(span >= 0 && span < 31)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }
  const signal = (request = new AbortController()).signal;
  loading.value = true;
  error.value = "";
  report.value = null;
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
  const { from, to, tenantId } = report.value;
  const signal = (download = new AbortController()).signal;
  error.value = "";
  exporting.value = true;
  try {
    const { data } = await api.get<Blob>(`${base.value}/export`, { params: { from, to }, responseType: "blob", signal });
    if (signal.aborted) return;
    const url = URL.createObjectURL(data);
    const link = document.createElement("a");
    link.href = url;
    link.download = `运营商会员转化-${tenantId}-${from}-${to}.xlsx`;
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

watch(() => props.tenantId, () => {
  cancelRequests();
  report.value = null;
  loading.value = exporting.value = false;
  void load();
}, { immediate: true });
onBeforeUnmount(cancelRequests);
</script>

<template>
  <main class="workspace">
    <h1>会员转化分析<span v-if="report"> · {{ report.operatorName }}</span></h1>
    <form class="range-form" aria-label="会员转化统计日期范围" @submit.prevent="load">
      <label>起始日期 <input v-model="from" type="date" required :disabled="loading || exporting" /></label>
      <label>结束日期 <input v-model="to" type="date" required :disabled="loading || exporting" /></label>
      <el-button native-type="submit" type="primary" :disabled="loading || exporting">查询</el-button>
      <el-button :disabled="!report || loading || exporting" @click="exportReport">{{ exporting ? '正在导出…' : '导出当前报表 Excel' }}</el-button>
    </form>
    <p>按北京时间统计，含起止日，最多 31 天。首次付费和续费按会员付款确认日统计，不包含成长等级变化。</p>
    <p>转化率只看区间内有充电实付、且首笔充电付款前未在本运营商付费开通会员的车主。
      每位车主按该笔充电付款日归组，统计截至所选结束日的首次开通。无可转化车主时显示「—」。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取会员转化分析…</p>
    <section v-if="report" class="panel">
      <h2>区间汇总 · {{ report.from }} 至 {{ report.to }}</h2>
      <dl class="totals">
        <div v-for="(label, key) in chartLabels" :key="key"><dt>{{ label }}</dt><dd>{{ display(report.total, key) }}</dd></div>
      </dl>
      <h2>每日趋势</h2>
      <label>图表指标
        <select v-model="metric"><option v-for="(label, key) in chartLabels" :key="key" :value="key">{{ label }}</option></select>
      </label>
      <ul class="bars" :aria-label="'每日' + chartLabels[metric]">
        <li v-for="day in report.days" :key="day.day">
          <time :datetime="day.day">{{ day.day }}</time>
          <span class="bar" aria-hidden="true"><span :style="{ width: `${chartMax ? 100 * Number(day[metric]) / chartMax : 0}%` }"></span></span>
          <span>{{ display(day, metric) }}</span>
        </li>
      </ul>
      <div class="table-scroll" tabindex="0" aria-label="会员转化每日明细">
        <table>
          <thead><tr><th scope="col">日期</th><th v-for="label in chartLabels" :key="label" scope="col">{{ label }}</th></tr></thead>
          <tbody><tr v-for="day in report.days" :key="day.day">
            <th scope="row">{{ day.day }}</th><td v-for="(_, key) in chartLabels" :key="key">{{ display(day, key) }}</td>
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
