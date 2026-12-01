<script setup lang="ts">
import { ElButton, ElInput, ElTag } from "element-plus";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { alarmKinds as kinds } from "./alarmKinds";

const props = defineProps<{ stationId: string; alarmId?: string }>();
const base = `/admin/stations/${encodeURIComponent(props.stationId)}/device-alarms`;
const ticketsPath = `#/stations/${encodeURIComponent(props.stationId)}/fault-tickets`;
const stationName = ref("");
const states = { OPEN: "待处理", PROCESSING: "处理中", CLOSED: "已关闭" };
const sources = { DEVICE_REPORT: "设备主动上报", HEARTBEAT_TIMEOUT: "心跳超时", COMMAND_TIMEOUT: "指令超时" };
const verifications = {
  PENDING: "待核实（不代表充电失败）", STARTED: "已核实供电", REJECTED: "已核实未启动",
  ENDED: "已核实会话结束", CONFIRMED: "已确认异常",
};
const actions = { PROCESS: "开始处理", CLOSE: "关闭告警" };
type Action = keyof typeof actions;

interface Alarm {
  id: string;
  deviceCode: string;
  deviceName: string;
  gunNo: string | null;
  kind: keyof typeof kinds;
  state: keyof typeof states;
  source: keyof typeof sources;
  severity: "WARNING" | "CRITICAL";
  openedAt: number;
  recoveredAt: number | null;
  orderNo: string | null;
  sessionId: string | null;
  commandId: string | null;
  verification: keyof typeof verifications | null;
  verifiedAt: number | null;
}
interface AlarmPage {
  stationName: string;
  items: Alarm[];
  nextBeforeId: string | null;
}
interface Detail {
  alarm: Alarm;
  faultTicketId: string | null;
  records: { action: Action; actor: string; note: string; recordedAt: number }[];
}

const alarms = ref<Alarm[]>([]), cursor = ref<string | null>(null);
const kind = ref(""), state = ref("");
const detail = ref<Detail | null>(null), selected = ref<string | null>(null);
const listError = ref(""), detailError = ref(""), notice = ref(""), note = ref("");
const loading = ref(false), working = ref(false);
const controller = new AbortController();
const { signal } = controller;

async function load(more = false) {
  if (loading.value || (more && !cursor.value)) return;
  loading.value = true;
  listError.value = "";
  try {
    const { data } = await api.get<ResponseBody<AlarmPage>>(base, { signal, params: {
      beforeId: more ? cursor.value : undefined,
      kind: kind.value || undefined,
      state: state.value || undefined,
    } });
    if (signal.aborted) return;
    stationName.value = data.data.stationName;
    alarms.value = more ? [...alarms.value, ...data.data.items] : data.data.items;
    cursor.value = data.data.nextBeforeId;
  } catch (cause) {
    if (!signal.aborted) listError.value = errorText(cause);
  } finally {
    loading.value = false;
  }
}

function filter() {
  alarms.value = [];
  cursor.value = null;
  void load();
}

async function open(alarmId: string) {
  if (working.value) return;
  working.value = true;
  if (selected.value !== alarmId) note.value = "";
  selected.value = alarmId;
  detail.value = null;
  detailError.value = notice.value = "";
  try {
    const { data } = await api.get<ResponseBody<Detail>>(`${base}/${alarmId}`, { signal });
    if (!signal.aborted) detail.value = data.data;
  } catch (cause) {
    if (!signal.aborted) detailError.value = errorText(cause);
  } finally {
    working.value = false;
  }
}

async function submit(action: Action) {
  if (!detail.value || working.value || loading.value || !note.value.trim()) return;
  const { alarm } = detail.value;
  working.value = true;
  detailError.value = notice.value = "";
  try {
    const { data } = await api.post<ResponseBody<Detail>>(`${base}/${alarm.id}/actions`, { action, note: note.value.trim() }, { signal });
    if (signal.aborted) return;
    detail.value = data.data;
    note.value = "";
    notice.value = action === "PROCESS" ? "已记录处理说明。" : "告警已关闭。";
    await load();
  } catch (cause) {
    if (!signal.aborted) detailError.value = errorText(cause);
  } finally {
    working.value = false;
  }
}

const time = (value: number) => new Date(value).toLocaleString("zh-CN");
function evidence(alarm: Alarm) {
  if (alarm.verification) {
    const label = verifications[alarm.verification];
    return alarm.verifiedAt === null ? label : `${label} · ${time(alarm.verifiedAt)}`;
  }
  return alarm.recoveredAt === null ? "尚未确认恢复" : `已恢复 · ${time(alarm.recoveredAt)}`;
}
onMounted(() => {
  void load();
  if (props.alarmId) void open(props.alarmId);
});
onBeforeUnmount(() => controller.abort());
</script>

<template>
  <main class="shell">
    <h1>设备告警<span v-if="stationName"> · {{ stationName }}</span></h1>
    <p>设备恢复、订单核实与人工处理分别记录。关闭告警不会改变设备或订单状态。</p>
    <div class="alarm-controls">
      <label>类型
        <select v-model="kind" :disabled="loading || working" @change="filter">
          <option value="">全部类型</option>
          <option v-for="(label, value) in kinds" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <label>处理状态
        <select v-model="state" :disabled="loading || working" @change="filter">
          <option value="">全部状态</option>
          <option v-for="(label, value) in states" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <el-button :disabled="loading || working" @click="load()">刷新列表</el-button>
    </div>
    <p v-if="listError" role="alert">{{ listError }}</p>
    <p v-else-if="loading && !alarms.length" role="status">正在读取告警…</p>
    <p v-else-if="!alarms.length">没有符合条件的设备告警。</p>
    <article v-for="alarm in alarms" :key="alarm.id" class="station alarm-row">
      <div>
        <h3>{{ kinds[alarm.kind] }} · {{ alarm.deviceName }}</h3>
        <p>{{ alarm.deviceCode }}<span v-if="alarm.gunNo"> / {{ alarm.gunNo }} 号枪</span> · {{ time(alarm.openedAt) }}</p>
        <p v-if="alarm.orderNo">订单 {{ alarm.orderNo }}</p>
        <div class="alarm-controls">
          <el-tag :type="alarm.severity === 'CRITICAL' ? 'danger' : 'warning'">{{ alarm.severity === 'CRITICAL' ? '严重' : '警告' }}</el-tag>
          <el-tag type="info">{{ states[alarm.state] }}</el-tag>
          <span>{{ evidence(alarm) }}</span>
        </div>
      </div>
      <el-button :disabled="working" @click="open(alarm.id)">查看记录</el-button>
    </article>
    <el-button v-if="cursor" :disabled="loading || working" @click="load(true)">加载更多告警</el-button>
    <section v-if="selected" class="station alarm-detail" aria-label="告警详情">
      <div class="alarm-controls">
        <h2>告警 #{{ selected }}</h2>
        <el-button :disabled="working" @click="open(selected)">刷新详情</el-button>
      </div>
      <p v-if="detailError" role="alert">{{ detailError }}</p>
      <p v-if="notice" role="status">{{ notice }}</p>
      <p v-if="working && !detail">正在读取详情…</p>
      <template v-if="detail">
        <p>{{ kinds[detail.alarm.kind] }} · {{ detail.alarm.deviceCode }} · {{ sources[detail.alarm.source] }}</p>
        <p>{{ states[detail.alarm.state] }} · {{ evidence(detail.alarm) }}</p>
        <p v-if="detail.faultTicketId">
          <a :href="`${ticketsPath}?ticketId=${encodeURIComponent(detail.faultTicketId)}`">查看关联工单 #{{ detail.faultTicketId }}</a>
        </p>
        <p v-else><a :href="`${ticketsPath}?alarmId=${encodeURIComponent(detail.alarm.id)}`">从此告警创建工单</a></p>
        <template v-if="detail.alarm.orderNo">
          <p>订单 {{ detail.alarm.orderNo }} · {{ detail.alarm.gunNo }} 号枪</p>
          <p>会话 {{ detail.alarm.sessionId }} · 指令 {{ detail.alarm.commandId }}</p>
        </template>
        <h3>处理记录</h3>
        <ol v-if="detail.records.length">
          <li v-for="record in detail.records" :key="record.action">
            <strong>{{ actions[record.action] }}</strong> · {{ record.actor }} · {{ time(record.recordedAt) }}
            <p class="record-note">{{ record.note }}</p>
          </li>
        </ol>
        <p v-else>暂无人工处理记录。</p>
        <template v-if="detail.alarm.state !== 'CLOSED'">
          <label for="alarm-note">处理说明（必填）</label>
          <el-input id="alarm-note" v-model="note" type="textarea" :maxlength="500" show-word-limit :disabled="working" />
          <div class="alarm-controls">
            <el-button v-if="detail.alarm.state === 'OPEN'" type="primary" :disabled="working || loading || !note.trim()" @click="submit('PROCESS')">开始处理</el-button>
            <el-button :disabled="working || loading || !note.trim()" @click="submit('CLOSE')">关闭告警</el-button>
          </div>
        </template>
      </template>
    </section>
  </main>
</template>

<style scoped>
.alarm-controls { display: flex; align-items: center; gap: 0.65rem; flex-wrap: wrap; }
.alarm-row, .alarm-detail { margin-block: 0.75rem; overflow-wrap: anywhere; }
.alarm-detail { display: block; }
.alarm-detail .alarm-controls { margin-block: 0.6rem; }
.record-note { white-space: pre-wrap; }
</style>
