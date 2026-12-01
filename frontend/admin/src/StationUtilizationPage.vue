<script setup lang="ts">
import { ElButton } from "element-plus";
import axios from "axios";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

interface Figures {
  capacityMs: number;
  occupiedMs: number;
  utilizationPercent: string | null;
}
interface Report {
  stationId: string;
  stationName: string;
  from: string;
  to: string;
  asOfMs: number;
  total: Figures;
  days: (Figures & { day: string })[];
  devices: (Figures & { deviceId: string; deviceCode: string; deviceName: string; gunCount: number })[];
}

const props = defineProps<{ stationId: string }>();
const base = `/admin/stations/${encodeURIComponent(props.stationId)}/device-utilization`;
const timeZone = "Asia/Shanghai";
const beijingDate = new Intl.DateTimeFormat("sv-SE", { timeZone });
const beijingClock = new Intl.DateTimeFormat("sv-SE", {
  timeZone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", second: "2-digit",
});
const to = ref(beijingDate.format(Date.now()));
const from = ref(new Date(Date.parse(`${to.value}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10));
const report = ref<Report | null>(null);
const error = ref(""), loading = ref(false), exporting = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;

const percent = (value: string | null) => value === null ? "无登记时长" : `${value}%`;
const hours = (millis: number) => (millis / 3600000).toFixed(2);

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
    link.download = `站点设备利用率-${stationId}-${from}-${to}.xlsx`;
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
    <h1>设备利用率<span v-if="report"> · {{ report.stationName }}</span></h1>
    <form class="range-form" aria-label="利用率统计日期范围" @submit.prevent="load">
      <label>起始日期 <input v-model="from" type="date" required :disabled="loading || exporting" /></label>
      <label>结束日期 <input v-model="to" type="date" required :disabled="loading || exporting" /></label>
      <el-button native-type="submit" type="primary" :disabled="loading || exporting">查询</el-button>
      <el-button :disabled="!report || loading || exporting" @click="exportReport">{{ exporting ? '正在导出…' : '导出当前报表 Excel' }}</el-button>
    </form>
    <p>按北京时间统计，含起止日，最多 31 天。利用率为会话占用时长除以已登记枪位时长，包含离线枪位，不代表实际通电时长或在线率。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取设备利用率…</p>
    <template v-if="report">
      <section class="panel">
        <h2>站点汇总 · {{ report.from }} 至 {{ report.to }}</h2>
        <p>统计快照：{{ beijingClock.format(report.asOfMs) }}（北京时间），当日只累计到快照时刻。</p>
        <dl class="figures">
          <div><dt>利用率</dt><dd>{{ percent(report.total.utilizationPercent) }}</dd></div>
          <div><dt>占用时长（小时）</dt><dd>{{ hours(report.total.occupiedMs) }}</dd></div>
          <div><dt>登记时长（小时）</dt><dd>{{ hours(report.total.capacityMs) }}</dd></div>
        </dl>
      </section>
      <section class="panel">
        <h2>每日利用率</h2>
        <ol class="trend" aria-label="每日利用率趋势">
          <li v-for="day in report.days" :key="day.day" :title="`${day.day}：${percent(day.utilizationPercent)}`">
            <time :datetime="day.day">{{ day.day.slice(5) }}</time>
            <span class="bar" aria-hidden="true"><span v-if="day.utilizationPercent !== null" :style="{ width: `${day.utilizationPercent}%` }"></span></span>
            <span>{{ percent(day.utilizationPercent) }}</span>
          </li>
        </ol>
      </section>
      <section class="panel">
        <h2>设备明细</h2>
        <p v-if="!report.devices.length">暂无登记设备。</p>
        <div v-else class="table-scroll" tabindex="0" aria-label="设备利用率表">
          <table>
            <thead><tr><th scope="col">设备</th><th scope="col">登记枪位数</th><th scope="col">占用时长（小时）</th><th scope="col">登记时长（小时）</th><th scope="col">利用率</th></tr></thead>
            <tbody><tr v-for="device in report.devices" :key="device.deviceId">
              <th scope="row">{{ device.deviceName }} <small>{{ device.deviceCode }}</small></th>
              <td>{{ device.gunCount }}</td><td>{{ hours(device.occupiedMs) }}</td><td>{{ hours(device.capacityMs) }}</td>
              <td>{{ percent(device.utilizationPercent) }}</td>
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
.figures dd { margin: 0.2rem 0 0; font-size: 1.25rem; font-weight: 600; }
.trend { padding: 0; list-style: none; font-variant-numeric: tabular-nums; }
.trend li { display: grid; grid-template-columns: 3.3rem minmax(1rem, 1fr) 6rem; align-items: center; gap: 0.55rem; margin-block: 0.45rem; }
.bar { display: block; height: 0.65rem; border-radius: 0.25rem; background: var(--el-fill-color-light); }
.bar span { display: block; height: 100%; border-radius: inherit; background: var(--el-color-primary); }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: 0.6rem; text-align: right; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
th:first-child { text-align: left; }
th small { font-weight: 400; color: var(--el-text-color-secondary); }
</style>
