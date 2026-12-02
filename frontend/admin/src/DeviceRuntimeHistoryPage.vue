<script setup lang="ts">
import { ElButton } from "element-plus";
import { onBeforeUnmount, reactive, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { alarmKinds } from "./alarmKinds";

const kinds = { SESSION_STARTED: "会话开始", SESSION_ENDED: "会话结束", METER_SAMPLE: "有效计量采样",
  ALARM_OPENED: "告警发生", ALARM_RESOLVED: "告警恢复" };
const evidence = { STARTED: "已核实供电", REJECTED: "已核实未启动", ENDED: "已核实会话结束" };
type Filters = { from: string; to: string; group: string; gunNo: string };
interface HistoryEvent {
  eventId: string; kind: keyof typeof kinds; occurredAt: string; gunNo: string | null;
  orderNo: string | null; sessionId: string | null; alarmKind: keyof typeof alarmKinds | null;
  verification: keyof typeof evidence | null;
  meter: { meterKwh: number; powerKw: number; voltageV: number; currentA: number } | null;
}
interface HistoryPage { stationName: string; deviceCode: string; items: HistoryEvent[]; nextBefore: string | null }

const props = defineProps<{ stationId: string; deviceId: string }>();
const today = () => new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(Date.now());
const defaults = () => { const day = today(); return { from: day, to: day, group: "", gunNo: "" }; };
const fields = reactive(defaults());
const result = ref<{ page: HistoryPage; filters: Filters }>();
const error = ref(""), busy = ref(false);
let request: AbortController | undefined;

async function load(more = false) {
  const previous = result.value;
  if (busy.value || (more && !previous?.page.nextBefore)) return;
  const filters = more && previous ? previous.filters : { ...fields, gunNo: fields.gunNo.trim().toUpperCase() };
  const days = (Date.parse(filters.to) - Date.parse(filters.from)) / 86400000;
  if (!(days >= 0 && days < 31)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }
  const signal = (request = new AbortController()).signal;
  busy.value = true;
  error.value = "";
  if (!more) result.value = undefined;
  try {
    const { data } = await api.get<ResponseBody<HistoryPage>>(
      `/admin/stations/${encodeURIComponent(props.stationId)}/devices/${encodeURIComponent(props.deviceId)}/runtime-history`,
      { signal, params: { from: filters.from, to: filters.to, group: filters.group || undefined,
        gunNo: filters.gunNo || undefined, before: more ? previous?.page.nextBefore : undefined } },
    );
    if (signal.aborted) return;
    const page = data.data;
    result.value = { filters, page: { ...page, items: more && previous ? [...previous.page.items, ...page.items] : page.items } };
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}

watch([() => props.stationId, () => props.deviceId], () => {
  request?.abort();
  Object.assign(fields, defaults());
  result.value = undefined;
  busy.value = false;
  void load();
}, { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>

<template>
  <main class="workspace">
    <RouterLink :to="`/stations/${encodeURIComponent(stationId)}/equipment`">返回设备与充电枪</RouterLink>
    <h1>设备运行历史<span v-if="result"> · {{ result.page.deviceCode }}</span></h1>
    <p v-if="result">{{ result.page.stationName }}</p>
    <p>只显示已留存事件，时间为北京时间。空白时段不代表设备停机；筛选枪号时不显示整桩告警。</p>
    <form class="panel filters" aria-label="设备运行历史筛选" @submit.prevent="load()">
      <label>起始日期<input v-model="fields.from" type="date" required :disabled="busy" /></label>
      <label>结束日期<input v-model="fields.to" type="date" required :disabled="busy" /></label>
      <label>事件类别<select v-model="fields.group" :disabled="busy">
        <option value="">全部</option><option value="SESSION">充电会话</option>
        <option value="METER">有效计量</option><option value="ALARM">设备告警</option>
      </select></label>
      <label>枪号<input v-model="fields.gunNo" maxlength="32" placeholder="完整枪号" :disabled="busy" /></label>
      <el-button type="primary" native-type="submit" :disabled="busy">查询</el-button>
    </form>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取运行历史…</p>
    <section v-if="result" class="panel" aria-label="设备运行历史结果">
      <p>{{ result.filters.from }} 至 {{ result.filters.to }} · 已加载 {{ result.page.items.length }} 条</p>
      <p v-if="!result.page.items.length">没有符合条件的已留存事件。</p>
      <ol v-else class="events" aria-label="运行时间线">
        <li v-for="item in result.page.items" :key="`${item.kind}:${item.eventId}`">
          <div class="event-head">
            <strong>{{ item.verification ? '告警核实' : kinds[item.kind] }}</strong>
            <time :datetime="item.occurredAt">{{ item.occurredAt.replace('T', ' ').replace(/\+08:00$/, '') }}</time>
            <span>{{ item.gunNo ? `枪号 ${item.gunNo}` : '整桩' }}</span>
          </div>
          <p v-if="item.meter">累计表读数 {{ item.meter.meterKwh }} kWh · 功率 {{ item.meter.powerKw }} kW · 电压 {{ item.meter.voltageV }} V · 电流 {{ item.meter.currentA }} A</p>
          <p v-if="item.alarmKind">{{ alarmKinds[item.alarmKind] ?? item.alarmKind }}<span v-if="item.verification"> · {{ evidence[item.verification] ?? item.verification }}</span></p>
          <details v-if="item.orderNo || item.sessionId"><summary>查看关联编号</summary>
            <div v-if="item.orderNo">订单：{{ item.orderNo }}</div>
            <div v-if="item.sessionId">会话：{{ item.sessionId }}</div>
          </details>
        </li>
      </ol>
      <el-button v-if="result.page.nextBefore" :disabled="busy" @click="load(true)">加载更早事件</el-button>
    </section>
  </main>
</template>

<style scoped>
.filters, .event-head { display: flex; flex-wrap: wrap; align-items: end; gap: 0.75rem; }
.filters label { display: grid; gap: 0.35rem; }
.events { list-style: none; padding: 0; }
.events > li { overflow-wrap: anywhere; padding: 0.75rem 1rem; border-left: 2px solid var(--el-border-color); border-bottom: 1px solid var(--el-border-color-light); }
.events p { margin: 0.4rem 0; }
summary { cursor: pointer; margin-top: 0.4rem; }
</style>
