<script setup lang="ts">
import { ElButton } from "element-plus";
import axios from "axios";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

const sourceLabels = { MANUAL: "人工发券", CAMPAIGN: "活动领取（含等级）", MEMBERSHIP_GIFT: "会员套餐赠券" };
interface Figures {
  issuedCount: number;
  redeemedCount: number;
  discountAmount: string;
  issuedRedeemedCount: number;
  issuedRedemptionPercent: string | null;
}
interface Report {
  stationId: string;
  stationName: string;
  from: string;
  to: string;
  total: Figures;
  sources: (Figures & { source: keyof typeof sourceLabels })[];
  days: (Figures & { day: string })[];
}

const props = defineProps<{ stationId: string }>();
const base = computed(() => `/admin/stations/${encodeURIComponent(props.stationId)}/coupon-analysis`);
const beijing = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" });
const to = ref(beijing.format(Date.now()));
const from = ref(new Date(Date.parse(`${to.value}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10));
const report = ref<Report | null>(null);
const error = ref(""), loading = ref(false), exporting = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;
const chartLabels = { issuedCount: "到账券数", redeemedCount: "核销券数", discountAmount: "账单优惠（元）" };
const columns = { ...chartLabels, issuedRedeemedCount: "本批截至期末已核销", issuedRedemptionPercent: "本批核销率" };
const chartMetric = ref<keyof typeof chartLabels>("redeemedCount");
const chartMax = computed(() => Math.max(0, ...(report.value?.days.map(row => Number(row[chartMetric.value])) ?? [])));
const display = (row: Figures, key: keyof Figures) => key === "issuedRedemptionPercent"
  ? (row[key] === null ? "—" : `${row[key]}%`) : row[key];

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
    link.download = `站点优惠券使用分析-${stationId}-${from}-${to}.xlsx`;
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
    <h1>优惠券使用分析<span v-if="report"> · {{ report.stationName }}</span></h1>
    <form class="range-form" aria-label="统计日期范围" @submit.prevent="load">
      <label>起始日期 <input v-model="from" type="date" required :disabled="loading || exporting" /></label>
      <label>结束日期 <input v-model="to" type="date" required :disabled="loading || exporting" /></label>
      <el-button native-type="submit" type="primary" :disabled="loading || exporting">查询</el-button>
      <el-button :disabled="!report || loading || exporting" @click="exportReport">{{ exporting ? '正在导出…' : '导出当前报表 Excel' }}</el-button>
    </form>
    <p>按北京时间统计，含起止日，最多 31 天。到账和核销按各自发生日计入；区间核销可包含此前发放的券。</p>
    <p>本批核销率只看所选区间内到账的券，核销统计至所选结束日；无到账券时显示「—」。优惠金额取出账时实际抵扣，退款不冲减。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取优惠券使用分析…</p>
    <template v-if="report">
      <section class="panel">
        <h2>渠道汇总 · {{ report.from }} 至 {{ report.to }}</h2>
        <p v-if="!report.total.issuedCount && !report.total.redeemedCount">该区间无到账或核销记录。</p>
        <div class="table-scroll" tabindex="0" aria-label="渠道汇总表">
          <table>
            <thead><tr><th scope="col">来源</th><th v-for="label in columns" :key="label" scope="col">{{ label }}</th></tr></thead>
            <tbody><tr v-for="row in report.sources" :key="row.source">
              <th scope="row">{{ sourceLabels[row.source] }}</th><td v-for="(_, key) in columns" :key="key">{{ display(row, key) }}</td>
            </tr></tbody>
            <tfoot><tr><th scope="row">合计</th><td v-for="(_, key) in columns" :key="key">{{ display(report.total, key) }}</td></tr></tfoot>
          </table>
        </div>
      </section>
      <section class="panel">
        <h2>每日趋势</h2>
        <label>图表指标
          <select v-model="chartMetric">
            <option v-for="(label, key) in chartLabels" :key="key" :value="key">{{ label }}</option>
          </select>
        </label>
        <ul class="bars" :aria-label="'每日' + chartLabels[chartMetric]">
          <li v-for="row in report.days" :key="row.day">
            <time :datetime="row.day">{{ row.day }}</time>
            <span class="bar" aria-hidden="true"><span :style="{ width: `${chartMax ? 100 * Number(row[chartMetric]) / chartMax : 0}%` }"></span></span>
            <span>{{ row[chartMetric] }}</span>
          </li>
        </ul>
        <div class="table-scroll" tabindex="0" aria-label="每日明细表">
          <table>
            <thead><tr><th scope="col">日期</th><th v-for="label in columns" :key="label" scope="col">{{ label }}</th></tr></thead>
            <tbody><tr v-for="row in report.days" :key="row.day">
              <th scope="row">{{ row.day }}</th><td v-for="(_, key) in columns" :key="key">{{ display(row, key) }}</td>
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
.bars li { display: grid; grid-template-columns: 6.4rem minmax(1rem, 1fr) clamp(4rem, 33%, 11rem); align-items: center; gap: 0.5rem; margin-block: 0.45rem; }
.bars li > :last-child { overflow-wrap: anywhere; text-align: right; }
.bar { display: block; height: 0.65rem; border-radius: 0.25rem; background: var(--el-fill-color-light); }
.bar span { display: block; height: 100%; border-radius: inherit; background: var(--el-color-primary); }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: 0.6rem; text-align: right; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
th:first-child { text-align: left; }
tfoot { font-weight: 600; }
</style>
