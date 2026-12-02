<script setup lang="ts">
import { ElButton } from "element-plus";
import { onBeforeUnmount, reactive, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

type Filters = { from: string; to: string; method: string; status: string; errorsOnly: boolean };
type ErrorKind = "SERVER_ERROR" | "UNHANDLED_EXCEPTION";
interface Entry { id: string; method: string; route: string; status: number; durationMs: number; errorKind: ErrorKind | null; createdAt: string }
interface RequestAuditPage { operatorName: string; items: Entry[]; nextBeforeId: string | null }

const props = defineProps<{ tenantId: string }>();
const today = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(Date.now());
const weekStart = new Date(Date.parse(`${today}T00:00:00Z`) - 6 * 86400000).toISOString().slice(0, 10);
const defaults: Filters = { from: weekStart, to: today, method: "", status: "", errorsOnly: false };
const methods = ["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE"];
const errors = { SERVER_ERROR: "服务端错误", UNHANDLED_EXCEPTION: "未处理异常" };
const fields = reactive({ ...defaults });
const result = ref<{ page: RequestAuditPage; filters: Filters }>();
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
    const { data } = await api.get<ResponseBody<RequestAuditPage>>(
      `/admin/operators/${encodeURIComponent(props.tenantId)}/request-audit`, { signal, params: {
        from: filters.from, to: filters.to, method: filters.method || undefined, status: filters.status || undefined,
        errorsOnly: filters.errorsOnly ? true : undefined, beforeId: more ? previous?.page.nextBeforeId : undefined,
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
    <h1>访问与异常日志<span v-if="result"> · {{ result.page.operatorName }}</span></h1>
    <p>仅显示可确认归属本运营商的后台请求，保留最近 30 天。时间为北京时间，不展示请求内容、实际地址或异常堆栈。</p>
    <form class="panel filters" aria-label="访问日志筛选" @submit.prevent="load()">
      <label>起始日期<input v-model="fields.from" type="date" required :disabled="busy" /></label>
      <label>结束日期<input v-model="fields.to" type="date" required :disabled="busy" /></label>
      <label>请求方法<select v-model="fields.method" :disabled="busy"><option value="">全部</option>
        <option v-for="method in methods" :key="method" :value="method">{{ method }}</option></select></label>
      <label>状态码<input v-model="fields.status" inputmode="numeric" pattern="[1-5][0-9]{2}" placeholder="例如 500" :disabled="busy" /></label>
      <label class="checkbox"><input v-model="fields.errorsOnly" type="checkbox" :disabled="busy" />仅服务端异常</label>
      <el-button type="primary" native-type="submit" :disabled="busy">查询</el-button>
    </form>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取访问日志…</p>
    <section v-if="result" class="panel" aria-label="访问日志结果">
      <p>已查询：{{ result.filters.from }} 至 {{ result.filters.to }} · 已加载 {{ result.page.items.length }} 条</p>
      <p v-if="!result.page.items.length">没有符合条件的访问日志。</p>
      <div v-else class="table-scroll" tabindex="0">
        <table aria-label="接口访问与异常日志">
          <thead><tr><th scope="col">日志编号</th><th scope="col">北京时间</th><th scope="col">方法</th>
            <th scope="col">路由模板</th><th scope="col">HTTP 状态</th><th scope="col">耗时（毫秒）</th><th scope="col">异常分类</th></tr></thead>
          <tbody><tr v-for="entry in result.page.items" :key="entry.id">
            <th scope="row">{{ entry.id }}</th>
            <td><time :datetime="entry.createdAt">{{ entry.createdAt.slice(0, 19).replace('T', ' ') }}</time></td>
            <td>{{ entry.method }}</td><td><code>{{ entry.route }}</code></td><td>{{ entry.status }}</td>
            <td>{{ entry.durationMs }}</td><td>{{ entry.errorKind ? errors[entry.errorKind] : '—' }}</td>
          </tr></tbody>
        </table>
      </div>
      <el-button v-if="result.page.nextBeforeId" :disabled="busy" @click="load(true)">加载更早日志</el-button>
    </section>
  </main>
</template>

<style scoped>
.filters { display: flex; flex-wrap: wrap; align-items: end; gap: 0.75rem; }
.filters label { display: grid; gap: 0.35rem; }
.filters .checkbox { display: flex; align-items: center; align-self: center; }
.table-scroll { overflow-x: auto; margin-block: 0.8rem; }
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; padding: 0.55rem; white-space: nowrap; border-bottom: 1px solid var(--el-border-color-light); }
</style>
