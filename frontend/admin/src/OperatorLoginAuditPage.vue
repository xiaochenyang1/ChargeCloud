<script setup lang="ts">
import { ElButton } from "element-plus";
import { onBeforeUnmount, reactive, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

type Filters = { from: string; to: string; adminId: string; success: string };
interface Entry { id: string; adminId: string; username: string; success: boolean; createdAt: string }
interface LoginAuditPage { operatorName: string; items: Entry[]; nextBeforeId: string | null }

const props = defineProps<{ tenantId: string }>();
const today = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(Date.now());
const weekStart = new Date(Date.parse(`${today}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10);
const defaults: Filters = { from: weekStart, to: today, adminId: "", success: "" };
const fields = reactive({ ...defaults });
const result = ref<{ page: LoginAuditPage; filters: Filters }>();
const error = ref(""), busy = ref(false);
let request: AbortController | undefined;

async function load(more = false) {
  const previous = result.value;
  if (busy.value || (more && !previous?.page.nextBeforeId)) return;
  const filters = more && previous ? previous.filters : { ...fields };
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
    const { data } = await api.get<ResponseBody<LoginAuditPage>>(
      `/admin/operators/${encodeURIComponent(props.tenantId)}/login-audit`, { signal, params: {
        from: filters.from, to: filters.to, adminId: filters.adminId || undefined,
        success: filters.success === "" ? undefined : filters.success === "true",
        beforeId: more ? previous?.page.nextBeforeId : undefined,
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

watch(() => props.tenantId, () => {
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
    <h1>登录审计<span v-if="result"> · {{ result.page.operatorName }}</span></h1>
    <p>仅显示功能启用后、登录时唯一属于本运营商的后台账号记录。时间为北京时间，历史日志不会按当前登录名补录。</p>
    <form class="panel audit-filters" aria-label="登录审计筛选" @submit.prevent="load()">
      <label>起始日期<input v-model="fields.from" type="date" required :disabled="busy" /></label>
      <label>结束日期<input v-model="fields.to" type="date" required :disabled="busy" /></label>
      <label>账号编号<input v-model="fields.adminId" inputmode="numeric" pattern="[1-9][0-9]{0,18}" :disabled="busy" /></label>
      <label>登录结果<select v-model="fields.success" :disabled="busy"><option value="">全部</option>
        <option value="true">成功</option><option value="false">失败</option></select></label>
      <el-button type="primary" native-type="submit" :disabled="busy">查询</el-button>
    </form>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取登录日志…</p>
    <section v-if="result" class="panel" aria-label="登录审计结果">
      <p>已查询：{{ result.filters.from }} 至 {{ result.filters.to }} · 已加载 {{ result.page.items.length }} 条</p>
      <p v-if="!result.page.items.length">没有符合条件的登录日志。</p>
      <div v-else class="table-scroll" tabindex="0">
        <table aria-label="登录日志">
          <thead><tr><th scope="col">日志编号</th><th scope="col">北京时间</th><th scope="col">账号编号</th>
            <th scope="col">登录时账号名</th><th scope="col">结果</th></tr></thead>
          <tbody><tr v-for="entry in result.page.items" :key="entry.id">
            <th scope="row">{{ entry.id }}</th>
            <td><time :datetime="entry.createdAt">{{ entry.createdAt.slice(0, 19).replace('T', ' ') }}</time></td>
            <td>{{ entry.adminId }}</td><td>{{ entry.username }}</td><td>{{ entry.success ? '成功' : '失败' }}</td>
          </tr></tbody>
        </table>
      </div>
      <el-button v-if="result.page.nextBeforeId" :disabled="busy" @click="load(true)">加载更早日志</el-button>
    </section>
  </main>
</template>

<style scoped>
.audit-filters { display: flex; flex-wrap: wrap; align-items: end; gap: 0.75rem; }
.audit-filters label { display: grid; gap: 0.35rem; }
.table-scroll { overflow-x: auto; margin-block: 0.8rem; }
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; padding: 0.55rem; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
</style>
