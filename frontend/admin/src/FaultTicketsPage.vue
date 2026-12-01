<script setup lang="ts">
import { ElButton, ElInput, ElTag } from "element-plus";
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { alarmKinds } from "./alarmKinds";

const props = defineProps<{ stationId: string; alarmId?: string; ticketId?: string }>();
const stationPath = `/stations/${encodeURIComponent(props.stationId)}`;
const base = `/admin${stationPath}/fault-tickets`;
const alertsPath = `#${stationPath}/device-alarms`;
const states = { OPEN: "待分派", ASSIGNED: "处理中", AWAITING_ACCEPTANCE: "待验收", ACCEPTED: "已验收" };
const labels = { CREATE: "创建工单", ASSIGN: "分派处理人", SUBMIT: "提交验收", RETURN: "退回处理", ACCEPT: "验收通过" };
type Action = Exclude<keyof typeof labels, "CREATE">;
type State = keyof typeof states;

interface Ticket {
  id: string;
  alarmId: string;
  deviceCode: string;
  deviceName: string;
  alarmKind: keyof typeof alarmKinds;
  gunNo: string | null;
  orderNo: string | null;
  assignee: string | null;
  assigneeId: string | null;
  state: State;
  revision: number;
  updatedAt: number;
}
interface Page {
  stationName: string;
  items: Ticket[];
  nextBeforeId: string | null;
}
interface Detail {
  ticket: Ticket;
  records: { action: keyof typeof labels; revision: number; actor: string; assignee: string | null; note: string; recordedAt: number }[];
  availableActions: Action[];
  assignees: { id: string; username: string }[];
}

const station = ref(""), cursor = ref<string | null>(null), tickets = ref<Ticket[]>([]);
const filter = ref<State | "">("");
const creatingFrom = ref(props.ticketId ? undefined : props.alarmId);
const detail = ref<Detail | null>(null), selected = ref(props.ticketId);
const action = ref<Action | "">(""), note = ref(""), creationNote = ref(""), assignee = ref("");
const loading = ref(false), working = ref(false);
const listError = ref(""), detailError = ref(""), creationError = ref(""), notice = ref("");
const candidates = computed(() => detail.value?.assignees.filter((item) => item.id !== detail.value?.ticket.assigneeId) ?? []);
const actions = computed(() => detail.value?.availableActions.filter((item) => item !== "ASSIGN" || candidates.value.length) ?? []);
const controller = new AbortController(), { signal } = controller;
const time = (value: number) => new Date(value).toLocaleString("zh-CN");
const alarmLink = (id: string) => `${alertsPath}?alarmId=${encodeURIComponent(id)}`;

async function load(more = false) {
  if (loading.value) return;
  loading.value = true;
  listError.value = "";
  try {
    const { data } = await api.get<ResponseBody<Page>>(base, {
      params: { state: filter.value || undefined, beforeId: more ? cursor.value : undefined }, signal,
    });
    if (signal.aborted) return;
    station.value = data.data.stationName;
    tickets.value = more ? [...tickets.value, ...data.data.items] : data.data.items;
    cursor.value = data.data.nextBeforeId;
  } catch (cause) {
    if (!signal.aborted) listError.value = errorText(cause);
  } finally {
    loading.value = false;
  }
}

function applyDetail(result: Detail) {
  detail.value = result;
  selected.value = result.ticket.id;
  action.value = "";
  assignee.value = "";
  note.value = "";
}

async function open(id: string) {
  if (working.value) return;
  working.value = true;
  selected.value = id;
  detail.value = null;
  detailError.value = notice.value = "";
  try {
    const { data } = await api.get<ResponseBody<Detail>>(`${base}/${encodeURIComponent(id)}`, { signal });
    if (!signal.aborted) applyDetail(data.data);
  } catch (cause) {
    if (!signal.aborted) detailError.value = errorText(cause);
  } finally {
    working.value = false;
  }
}

async function create() {
  if (!creatingFrom.value || !creationNote.value.trim() || working.value || loading.value) return;
  working.value = true;
  creationError.value = "";
  try {
    const { data } = await api.post<ResponseBody<Detail>>(base, { alarmId: creatingFrom.value, note: creationNote.value.trim() }, { signal });
    if (signal.aborted) return;
    creatingFrom.value = undefined;
    applyDetail(data.data);
    notice.value = "已打开告警关联的工单。";
    await load();
  } catch (cause) {
    if (!signal.aborted) creationError.value = errorText(cause);
  } finally {
    working.value = false;
  }
}

async function submit() {
  const selectedAction = action.value;
  if (!detail.value || !selectedAction || !note.value.trim() || working.value || loading.value
      || (selectedAction === "ASSIGN" && !assignee.value)) return;
  const { ticket } = detail.value;
  working.value = true;
  detailError.value = notice.value = "";
  try {
    const { data } = await api.post<ResponseBody<Detail>>(`${base}/${ticket.id}/actions`, {
      action: selectedAction, expectedRevision: ticket.revision, note: note.value.trim(),
      ...(selectedAction === "ASSIGN" ? { assigneeId: assignee.value } : {}),
    }, { signal });
    if (signal.aborted) return;
    applyDetail(data.data);
    notice.value = "工单已更新。";
    await load();
  } catch (cause) {
    if (!signal.aborted) detailError.value = errorText(cause);
  } finally {
    working.value = false;
  }
}

onMounted(() => {
  void load();
  if (props.ticketId) void open(props.ticketId);
});
onBeforeUnmount(() => controller.abort());
</script>

<template>
  <main class="shell">
    <h1>故障工单<span v-if="station"> · {{ station }}</span></h1>
    <p>工单验收只结束处理流程，不代表告警恢复或充电订单已核实。</p>
    <p><a :href="alertsPath">返回设备告警</a></p>
    <form v-if="creatingFrom" class="station ticket-panel" aria-label="从告警创建工单" @submit.prevent="create">
      <h2>从告警 #{{ creatingFrom }} 建单</h2>
      <p>同一告警只关联一张工单；若已建单，将打开原工单。</p>
      <p v-if="creationError" role="alert">{{ creationError }}</p>
      <label for="fault-ticket-description">故障说明（必填）</label>
      <el-input id="fault-ticket-description" v-model="creationNote" type="textarea" :maxlength="500" :disabled="working" />
      <el-button native-type="submit" type="primary" :disabled="working || loading || !creationNote.trim()">创建工单</el-button>
    </form>
    <div class="ticket-controls">
      <label>工单状态
        <select v-model="filter" :disabled="loading || working" @change="load()">
          <option value="">全部状态</option>
          <option v-for="(label, key) in states" :key="key" :value="key">{{ label }}</option>
        </select>
      </label>
      <el-button :disabled="loading || working" @click="load()">刷新列表</el-button>
    </div>
    <p v-if="listError" role="alert">{{ listError }}</p>
    <p v-else-if="loading && !tickets.length" role="status">正在读取工单…</p>
    <p v-else-if="!tickets.length">没有符合条件的工单。可从设备告警详情建单。</p>
    <article v-for="ticket in tickets" :key="ticket.id" class="station">
      <div>
        <h3>#{{ ticket.id }} · {{ alarmKinds[ticket.alarmKind] }} · {{ ticket.deviceName }}</h3>
        <p>{{ ticket.deviceCode }}<span v-if="ticket.gunNo"> / {{ ticket.gunNo }} 号枪</span></p>
        <div class="ticket-controls"><el-tag>{{ states[ticket.state] }}</el-tag> {{ ticket.assignee ?? '待分派' }} · {{ time(ticket.updatedAt) }}</div>
      </div>
      <el-button :disabled="working || loading" @click="open(ticket.id)">查看工单</el-button>
    </article>
    <el-button v-if="cursor && !listError" :disabled="loading || working" @click="load(true)">加载更多工单</el-button>
    <section v-if="selected" class="station ticket-panel" aria-label="工单详情">
      <div class="ticket-controls">
        <h2>工单 #{{ selected }}</h2>
        <el-button :disabled="working" @click="open(selected)">刷新详情</el-button>
      </div>
      <p v-if="notice" role="status">{{ notice }}</p>
      <p v-if="detailError" role="alert">{{ detailError }}</p>
      <p v-if="working && !detail">正在读取工单详情…</p>
      <template v-if="detail">
        <p>{{ states[detail.ticket.state] }} · 处理人：{{ detail.ticket.assignee ?? '未分派' }}</p>
        <p><a :href="alarmLink(detail.ticket.alarmId)">查看关联告警 #{{ detail.ticket.alarmId }}</a> · {{ alarmKinds[detail.ticket.alarmKind] }} · {{ detail.ticket.deviceCode }}<span v-if="detail.ticket.gunNo"> / {{ detail.ticket.gunNo }} 号枪</span></p>
        <p v-if="detail.ticket.orderNo">充电订单 {{ detail.ticket.orderNo }}</p>
        <h3>流转记录</h3>
        <ol>
          <li v-for="record in detail.records" :key="record.revision">
            <strong>{{ labels[record.action] }}</strong> · {{ record.actor }} · {{ time(record.recordedAt) }}
            <span v-if="record.assignee"> · 分派给 {{ record.assignee }}</span>
            <p class="ticket-note">{{ record.note }}</p>
          </li>
        </ol>
        <form v-if="actions.length" aria-label="工单操作" @submit.prevent="submit">
          <div class="ticket-controls">
            <label>操作
              <select v-model="action" :disabled="working" @change="assignee = ''">
                <option value="">请选择操作</option>
                <option v-for="choice in actions" :key="choice" :value="choice">{{ labels[choice] }}</option>
              </select>
            </label>
            <label v-if="action === 'ASSIGN'">处理人
              <select v-model="assignee" :disabled="working">
                <option value="">请选择处理人</option>
                <option v-for="candidate in candidates" :key="candidate.id" :value="candidate.id">{{ candidate.username }}</option>
              </select>
            </label>
          </div>
          <label for="fault-ticket-note">操作说明（必填）</label>
          <el-input id="fault-ticket-note" v-model="note" type="textarea" :maxlength="500" :disabled="working" />
          <el-button native-type="submit" type="primary" :disabled="working || loading || !action || !note.trim() || (action === 'ASSIGN' && !assignee)">确认操作</el-button>
        </form>
      </template>
    </section>
  </main>
</template>

<style scoped>
.ticket-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 0.7rem; }
.station { margin-block: 0.75rem; overflow-wrap: anywhere; }
.ticket-panel { display: block; }
.ticket-panel .el-textarea { margin-block: 0.5rem; }
.ticket-note { white-space: pre-wrap; }
</style>
