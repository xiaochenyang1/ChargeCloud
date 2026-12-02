<script setup lang="ts">
import { ElButton } from "element-plus";
import { onBeforeUnmount, reactive, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

type Action = "START" | "STOP";
type Filters = { from: string; to: string; action: Action | ""; deviceCode: string };
interface Entry {
  action: Action; commandId: string; orderNo: string; sessionId: string; deviceCode: string; gunNo: string;
  requestedAt: string; expiresAt: string; dispatchCount: number; lastDispatchAt: string | null;
  acknowledged: boolean; receiptCount: number; lastReceiptAt: string | null; stopCompletedAt: string | null;
}
interface LogPage { stationName: string; items: Entry[]; nextBefore: string | null }

const props = defineProps<{ stationId: string }>();
const today = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(Date.now());
const weekStart = new Date(Date.parse(`${today}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10);
const defaults: Filters = { from: weekStart, to: today, action: "", deviceCode: "" };
const fields = reactive({ ...defaults });
const result = ref<{ page: LogPage; filters: Filters }>();
const error = ref(""), busy = ref(false);
let request: AbortController | undefined;

function time(value: string | null) {
  return value ? value.replace("T", " ").replace(/\+08:00$/, "") : "—";
}

async function load(more = false) {
  const previous = result.value;
  if (busy.value || (more && !previous?.page.nextBefore)) return;
  const filters = more && previous ? previous.filters : { ...fields, deviceCode: fields.deviceCode.trim() };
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
    const { data } = await api.get<ResponseBody<LogPage>>(
      `/admin/stations/${encodeURIComponent(props.stationId)}/device-operation-logs`, { signal, params: {
        from: filters.from, to: filters.to, action: filters.action || undefined,
        deviceCode: filters.deviceCode || undefined, before: more ? previous?.page.nextBefore : undefined,
      } },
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

watch(() => props.stationId, () => {
  request?.abort();
  Object.assign(fields, defaults);
  result.value = undefined;
  busy.value = false;
  void load();
}, { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>

<template>
  <main class="workspace">
    <h1>设备操作日志<span v-if="result"> · {{ result.page.stationName }}</span></h1>
    <p>只读查询现有启停记录，时间为北京时间。下发次数含会话状态查询；接收确认和回执均不能证明已供电、已停止或反映实时枪位。</p>
    <form class="panel filters" aria-label="设备操作日志筛选" @submit.prevent="load()">
      <label>起始日期<input v-model="fields.from" type="date" required :disabled="busy" /></label>
      <label>结束日期<input v-model="fields.to" type="date" required :disabled="busy" /></label>
      <label>操作类型<select v-model="fields.action" :disabled="busy">
        <option value="">全部</option><option value="START">启动</option><option value="STOP">停止</option>
      </select></label>
      <label>设备编号<input v-model="fields.deviceCode" maxlength="64" placeholder="完整设备编号" :disabled="busy" /></label>
      <el-button type="primary" native-type="submit" :disabled="busy">查询</el-button>
    </form>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取设备操作日志…</p>
    <section v-if="result" class="panel" aria-label="设备操作日志结果">
      <p>请求日期：{{ result.filters.from }} 至 {{ result.filters.to }} · 已加载 {{ result.page.items.length }} 条</p>
      <p v-if="!result.page.items.length">没有符合条件的设备操作日志。</p>
      <div v-else class="table-scroll" tabindex="0">
        <table aria-label="设备启停指令与回执">
          <thead><tr><th scope="col">操作 / 请求时间</th><th scope="col">设备 / 枪号</th><th scope="col">下发次数 / 最近下发</th>
            <th scope="col">接收确认</th><th scope="col">归档回执 / 最近接收</th><th scope="col">会话结束证据</th><th scope="col">追踪信息</th></tr></thead>
          <tbody><tr v-for="entry in result.page.items" :key="`${entry.action}:${entry.commandId}`">
            <th scope="row">{{ entry.action === 'START' ? '启动' : '停止' }}<br />{{ time(entry.requestedAt) }}</th>
            <td>{{ entry.deviceCode }} / {{ entry.gunNo }}</td>
            <td>{{ entry.dispatchCount }} 次<br />{{ time(entry.lastDispatchAt) }}</td>
            <td>{{ entry.acknowledged ? '已记录 ACK' : '未记录 ACK' }}</td>
            <td>{{ entry.receiptCount }} 条<br />{{ time(entry.lastReceiptAt) }}</td>
            <td>{{ entry.action === 'START' ? '—' : entry.stopCompletedAt ? time(entry.stopCompletedAt) : '未记录结束证据' }}</td>
            <td><details><summary>查看编号</summary>
              <dl><dt>指令</dt><dd>{{ entry.commandId }}</dd><dt>会话</dt><dd>{{ entry.sessionId }}</dd>
                <dt>订单</dt><dd>{{ entry.orderNo }}</dd><dt>当前指令到期时间</dt><dd>{{ time(entry.expiresAt) }}</dd></dl>
            </details></td>
          </tr></tbody>
        </table>
      </div>
      <el-button v-if="result.page.nextBefore" :disabled="busy" @click="load(true)">加载更早日志</el-button>
    </section>
  </main>
</template>

<style scoped>
.filters { display: flex; flex-wrap: wrap; align-items: end; gap: 0.75rem; }
.filters label { display: grid; gap: 0.35rem; }
.table-scroll { overflow-x: auto; margin-block: 0.8rem; }
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; vertical-align: top; padding: 0.55rem; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
summary { cursor: pointer; }
dd { margin: 0 0 0.4rem; }
</style>
