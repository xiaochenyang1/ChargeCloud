<script setup lang="ts">
import { ElButton } from "element-plus";
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { operationsRange, validOperationsRange, type OperationsRange } from "./operationsRange";

interface Figures {
  createdOrders: number; energyKwh: string; paidAmount: string; refundedAmount: string; netAmount: string; alarms: number;
}
interface Overview extends OperationsRange {
  stationCount: number;
  equipment: { devices: number; online: number; offline: number; maintenance: number };
  total: Figures;
  days: (Figures & { day: string })[];
  ranking: (Figures & { rank: number; stationId: string; stationName: string })[];
}
const metrics = {
  createdOrders: "创建订单（笔）", energyKwh: "已出账电量（kWh）", netAmount: "净收款（元）", alarms: "新发告警（条）",
} as const;
const trend = ref<keyof typeof metrics>("netAmount");
const range = ref(operationsRange()), report = ref<Overview | null>(null);
const loading = ref(false), error = ref("");
const aborter = new AbortController();
const signal = aborter.signal;
const dateQuery = computed(() => report.value ? { from: report.value.from, to: report.value.to } : undefined);
const peak = computed(() => Math.max(0, ...(report.value?.days.map(row => Math.abs(Number(row[trend.value]))) ?? [])));

function barStyle(value: number | string) {
  const amount = Number(value);
  const width = peak.value ? (Math.abs(amount) / peak.value) * 50 : 0;
  return { left: `${amount < 0 ? 50 - width : 50}%`, width: `${width}%` };
}

async function load(preset?: number) {
  if (loading.value) return;
  if (preset !== undefined) range.value = operationsRange(undefined, undefined, preset);
  const params = { ...range.value };
  error.value = "";
  if (!validOperationsRange(params)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }
  loading.value = true;
  report.value = null;
  try {
    const { data } = await api.get<ResponseBody<Overview>>("/admin/operations-dashboard", { params, signal });
    if (!signal.aborted) report.value = data.data;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) loading.value = false;
  }
}

onMounted(() => void load());
onBeforeUnmount(() => aborter.abort());
</script>

<template>
  <main class="workspace">
    <div class="heading"><h1>运营工作台</h1><router-link class="action" to="/">返回站点管理</router-link></div>
    <section class="panel">
      <form class="toolbar" aria-label="统计日期范围" @submit.prevent="load()">
        <label>开始日期 <input v-model="range.from" type="date" required /></label>
        <label>结束日期 <input v-model="range.to" type="date" required /></label>
        <el-button native-type="submit" type="primary" :disabled="loading">刷新数据</el-button>
        <el-button :disabled="loading" @click="load(1)">今天</el-button>
        <el-button :disabled="loading" @click="load(7)">近 7 天</el-button>
        <el-button :disabled="loading" @click="load(30)">近 30 天</el-button>
      </form>
      <p>只统计已授权站点，日期均为北京时间。金额只含充电流水；净收款为本地实收减成功退款。</p>
      <p v-if="loading" role="status">正在加载工作台…</p>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
    </section>
    <template v-if="report">
      <section class="panel" aria-label="区间总览">
        <div class="heading">
          <h2>区间总览 · {{ report.from }} 至 {{ report.to }}</h2>
          <router-link v-if="report.stationCount" class="action" :to="{ path: '/orders', query: dateQuery }">查看区间订单</router-link>
        </div>
        <p v-if="!report.stationCount">当前账号没有获授权的站点。</p>
        <dl v-else class="metrics">
          <div v-for="(label, key) in metrics" :key="key"><dt>{{ label }}</dt><dd>{{ report.total[key] }}</dd></div>
          <div><dt>实收（元）</dt><dd>{{ report.total.paidAmount }}</dd></div>
          <div><dt>成功退款（元）</dt><dd>{{ report.total.refundedAmount }}</dd></div>
        </dl>
      </section>
      <template v-if="report.stationCount">
        <section class="panel" aria-label="当前设备概况">
          <h2>当前设备概况</h2>
          <p>不受日期筛选影响；维护可与在线或离线同时存在。</p>
          <dl class="metrics">
            <div><dt>获授权站点</dt><dd>{{ report.stationCount }}</dd></div>
            <div><dt>登记设备</dt><dd>{{ report.equipment.devices }}</dd></div>
            <div><dt>在线</dt><dd>{{ report.equipment.online }}</dd></div>
            <div><dt>离线</dt><dd>{{ report.equipment.offline }}</dd></div>
            <div><dt>维护中</dt><dd>{{ report.equipment.maintenance }}</dd></div>
          </dl>
        </section>
        <section class="panel" aria-label="每日趋势">
          <div class="heading">
            <h2>每日趋势</h2>
            <label>趋势指标 <select v-model="trend"><option v-for="(label, key) in metrics" :key="key" :value="key">{{ label }}</option></select></label>
          </div>
          <ol class="trend">
            <li v-for="day in report.days" :key="day.day">
              <span>{{ day.day }}</span>
              <span class="track" aria-hidden="true"><span :class="{ negative: Number(day[trend]) < 0 }" :style="barStyle(day[trend])"></span></span>
              <strong>{{ day[trend] }}</strong>
            </li>
          </ol>
        </section>
        <section class="panel" aria-label="站点净收款排行">
          <h2>站点净收款排行</h2>
          <p>最多显示 10 个站点；区间总览包含全部获授权站点。</p>
          <div class="table-scroll"><table>
            <thead><tr><th scope="col">名次</th><th scope="col">站点</th><th scope="col">净收款（元）</th><th scope="col">操作</th></tr></thead>
            <tbody><tr v-for="station in report.ranking" :key="station.stationId">
              <td>{{ station.rank }}</td><td>{{ station.stationName }}</td><td>{{ station.netAmount }}</td>
              <td class="row-links">
                <router-link :to="{ path: `/stations/${station.stationId}/operations`, query: dateQuery }">站点统计</router-link>
                <router-link :to="{ path: '/orders', query: { ...dateQuery, stationId: station.stationId } }">本站订单</router-link>
                <router-link :to="`/stations/${station.stationId}/equipment`">设备</router-link>
              </td>
            </tr></tbody>
          </table></div>
        </section>
      </template>
    </template>
  </main>
</template>

<style scoped>
.toolbar, .row-links { display: flex; flex-wrap: wrap; align-items: center; gap: 0.7rem; }
.toolbar .el-button + .el-button { margin-left: 0; }
.metrics { display: grid; grid-template-columns: repeat(auto-fit, minmax(10rem, 1fr)); gap: 0.75rem; }
.metrics > div { border: 1px solid var(--el-border-color-light); border-radius: 0.5rem; padding: 0.75rem; }
.metrics dd { margin: 0.35rem 0 0; font-size: 1.25rem; font-weight: 600; overflow-wrap: anywhere; }
.trend { padding: 0; list-style: none; }
.trend li { display: grid; grid-template-columns: 7rem minmax(2rem, 1fr) minmax(4rem, auto); gap: 0.5rem; align-items: center; margin: 0.35rem 0; }
.track { height: 0.65rem; position: relative; background: var(--el-fill-color-light); }
.track::after { content: ""; position: absolute; inset: 0 auto 0 50%; border-left: 1px solid var(--el-border-color-dark); }
.track span { position: absolute; inset-block: 0; background: var(--el-color-primary); }
.track .negative { background: var(--el-color-danger); }
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; }
th, td { padding: 0.5rem; text-align: left; border-bottom: 1px solid var(--el-border-color-light); }
</style>
