<script setup lang="ts">
import { ElButton } from "element-plus";
import { onBeforeUnmount, reactive, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

interface Entry {
  id: string;
  operation: string;
  createdAt: string;
  actorId: string | null;
  actorUsername: string | null;
  targetAdminId: string | null;
  targetAdminUsername: string | null;
  stationId: string | null;
  stationName: string | null;
  reason: string | null;
  oldPublished: boolean | null;
  newPublished: boolean | null;
}
interface AuditPage { operatorName: string; items: Entry[]; nextBeforeId: string | null }
type Filters = { from: string; to: string; actorId: string; stationId: string; targetAdminId: string; operation: string };

const props = defineProps<{ tenantId: string }>();
const today = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(Date.now());
const weekStart = new Date(Date.parse(`${today}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10);
const defaults: Filters = { from: weekStart, to: today, actorId: "", stationId: "", targetAdminId: "", operation: "" };
const fields = reactive({ ...defaults });
const applied = ref<Filters | null>(null);
const rows = ref<Entry[]>([]), cursor = ref<string | null>(null), operator = ref("");
const error = ref(""), busy = ref(false);
let request: AbortController | undefined;

async function load(more = false) {
  if (busy.value || (more && (!applied.value || !cursor.value))) return;
  const filters = more && applied.value ? applied.value : { ...fields, operation: fields.operation.trim().toUpperCase() };
  const days = (Date.parse(filters.to) - Date.parse(filters.from)) / 86400000;
  if (!(days >= 0 && days < 31)) {
    error.value = "请选择有效的日期范围，最多 31 天（含起止日）。";
    return;
  }

  const signal = (request = new AbortController()).signal;
  const params = {
    from: filters.from, to: filters.to,
    actorId: filters.actorId || undefined, stationId: filters.stationId || undefined,
    targetAdminId: filters.targetAdminId || undefined, operation: filters.operation || undefined,
    beforeId: more ? cursor.value : undefined,
  };
  busy.value = true;
  error.value = "";
  if (!more) {
    applied.value = null;
    rows.value = [];
    cursor.value = null;
  }
  try {
    const { data } = await api.get<ResponseBody<AuditPage>>(
      `/admin/operators/${encodeURIComponent(props.tenantId)}/operation-audit`, { params, signal },
    );
    if (signal.aborted) return;
    rows.value = more ? [...rows.value, ...data.data.items] : data.data.items;
    cursor.value = data.data.nextBeforeId;
    operator.value = data.data.operatorName;
    applied.value = filters;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}

watch(() => props.tenantId, () => {
  request?.abort();
  Object.assign(fields, defaults);
  operator.value = "";
  busy.value = false;
  void load();
}, { immediate: true });
onBeforeUnmount(() => request?.abort());

function published(value: boolean | null) { return value === null ? "—" : value ? "已发布" : "未发布"; }
</script>

<template>
  <main class="workspace">
    <h1>操作审计<span v-if="operator"> · {{ operator }}</span></h1>
    <p>仅显示本运营商留存的操作日志。使用北京时间，最多查询 31 天；外部操作者的身份和说明不展示。</p>
    <form class="panel audit-filters" aria-label="操作审计筛选" @submit.prevent="load()">
      <label>起始日期<input v-model="fields.from" type="date" required :disabled="busy" /></label>
      <label>结束日期<input v-model="fields.to" type="date" required :disabled="busy" /></label>
      <label>操作者编号<input v-model="fields.actorId" inputmode="numeric" pattern="[1-9][0-9]{0,18}" :disabled="busy" /></label>
      <label>站点编号<input v-model="fields.stationId" inputmode="numeric" pattern="[1-9][0-9]{0,18}" :disabled="busy" /></label>
      <label>目标账号编号<input v-model="fields.targetAdminId" inputmode="numeric" pattern="[1-9][0-9]{0,18}" :disabled="busy" /></label>
      <label>操作编码<input v-model="fields.operation" maxlength="64" placeholder="例如 STATION_ACCOUNT_DISABLE" :disabled="busy" /></label>
      <el-button type="primary" native-type="submit" :disabled="busy">查询</el-button>
    </form>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取操作日志…</p>
    <section v-if="applied" class="panel" aria-label="操作审计结果">
      <p>已查询：{{ applied.from }} 至 {{ applied.to }} · 已加载 {{ rows.length }} 条</p>
      <p v-if="!rows.length">没有符合条件的操作日志。</p>
      <div v-else class="table-scroll" tabindex="0">
        <table aria-label="操作日志">
          <thead><tr><th scope="col">日志编号</th><th scope="col">北京时间</th><th scope="col">操作编码</th>
            <th scope="col">操作者</th><th scope="col">站点</th><th scope="col">目标账号</th><th scope="col">说明</th></tr></thead>
          <tbody><tr v-for="row in rows" :key="row.id">
            <th scope="row">{{ row.id }}</th>
            <td><time :datetime="row.createdAt">{{ row.createdAt.slice(0, 19).replace('T', ' ') }}</time></td>
            <td>{{ row.operation }}</td>
            <td>{{ row.actorId ? `${row.actorUsername}（${row.actorId}）` : '不可见' }}</td>
            <td>{{ row.stationId ? `${row.stationName}（${row.stationId}）` : '—' }}</td>
            <td>{{ row.targetAdminId ? `${row.targetAdminUsername}（${row.targetAdminId}）` : '—' }}</td>
            <td class="note">
              <span v-if="row.oldPublished !== null || row.newPublished !== null">{{ published(row.oldPublished) }} → {{ published(row.newPublished) }}<br /></span>
              {{ row.reason ?? '—' }}
            </td>
          </tr></tbody>
        </table>
      </div>
      <el-button v-if="cursor" :disabled="busy" @click="load(true)">加载更早日志</el-button>
    </section>
  </main>
</template>

<style scoped>
.audit-filters { display: flex; flex-wrap: wrap; align-items: end; gap: 0.75rem; }
.audit-filters label { display: grid; gap: 0.35rem; }
.audit-filters input { max-width: 100%; }
.table-scroll { overflow-x: auto; margin-block: 0.8rem; }
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; padding: 0.55rem; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
.note { min-width: 12rem; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
