<script setup lang="ts">
import { ElButton } from "element-plus";
import { computed, onBeforeUnmount, reactive, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";

interface Account { id: string; username: string; role: "OPERATOR_ADMIN" | "STATION_MANAGER"; enabled: boolean; manageable: boolean }
interface Accounts { operatorName: string; items: Account[]; nextBeforeId: string | null }
interface Station { id: string; name: string }
interface Stations { items: Station[]; nextAfterId: string | null }
type Mode = "create" | "rename" | "status" | "password";

const props = defineProps<{ tenantId: string }>();
const base = computed(() => `/admin/operators/${encodeURIComponent(props.tenantId)}/admin-accounts`);
const rows = ref<Account[]>([]), stations = ref<Station[]>([]);
const before = ref<string | null>(null), afterStation = ref<string | null>(null);
const operator = ref(""), error = ref(""), notice = ref("");
const busy = ref(false), loaded = ref(false);
const mode = ref<Mode | null>(null), target = ref<Account | null>(null);
const fields = reactive({ username: "", password: "", stationId: "", reason: "" });
const heading = computed(() => {
  if (mode.value === "create") return "新增站长";
  if (mode.value === "rename") return "编辑登录名";
  if (mode.value === "password") return "重置密码";
  return target.value?.enabled ? "停用账号" : "启用账号";
});
let tenantRequests = new AbortController();

async function run(action: (signal: AbortSignal) => Promise<void>) {
  if (busy.value) return;
  const signal = tenantRequests.signal;
  busy.value = true;
  error.value = "";
  try {
    await action(signal);
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}

async function loadAccounts(signal: AbortSignal, more = false) {
  const { data } = await api.get<ResponseBody<Accounts>>(base.value, { params: { beforeId: more ? before.value : undefined }, signal });
  if (signal.aborted) return;
  rows.value = more ? [...rows.value, ...data.data.items] : data.data.items;
  before.value = data.data.nextBeforeId;
  operator.value = data.data.operatorName;
  loaded.value = true;
}

async function loadStations(signal: AbortSignal, more = false) {
  const { data } = await api.get<ResponseBody<Stations>>("/admin/stations", {
    params: { tenantId: props.tenantId, afterId: more ? afterStation.value : undefined, size: 50 }, signal,
  });
  if (signal.aborted) return;
  stations.value = more ? [...stations.value, ...data.data.items] : data.data.items;
  afterStation.value = data.data.nextAfterId;
}

function open(next: Mode, account: Account | null = null) {
  if (busy.value || (next !== "create" && !account?.manageable)) return;
  mode.value = next;
  target.value = account;
  Object.assign(fields, { username: account?.username ?? "", password: "", stationId: "", reason: "" });
  notice.value = error.value = "";
  if (next === "create") void run(signal => loadStations(signal));
}

function close() {
  mode.value = null;
  target.value = null;
  fields.password = "";
}

function save() {
  const action = mode.value, account = target.value;
  if (!action || (action !== "create" && !account?.manageable) || busy.value) return;
  const reason = fields.reason.trim();
  if (!reason) { error.value = "请填写操作原因。"; return; }
  const { username, password, stationId } = fields;
  if ((action === "create" || action === "password") && (password.length < 8 || new TextEncoder().encode(password).length > 72)) {
    error.value = "密码至少 8 个字符，UTF-8 长度最多 72 字节。";
    return;
  }
  fields.password = "";
  const name = heading.value;
  void run(async signal => {
    const url = account ? `${base.value}/${encodeURIComponent(account.id)}` : base.value;
    if (action === "create") await api.post(url, { username, password, stationId, reason }, { signal });
    else if (action === "rename") await api.put(url, { username, reason }, { signal });
    else if (action === "status") await api.put(`${url}/status`, { enabled: !account?.enabled, reason }, { signal });
    else await api.put(`${url}/password`, { password, reason }, { signal });
    if (signal.aborted) return;
    notice.value = `${name}成功。`;
    close();
    await loadAccounts(signal);
  });
}

watch(() => props.tenantId, () => {
  tenantRequests.abort();
  tenantRequests = new AbortController();
  close();
  busy.value = loaded.value = false;
  rows.value = [];
  stations.value = [];
  operator.value = notice.value = "";
  before.value = afterStation.value = null;
  void run(signal => loadAccounts(signal));
}, { immediate: true });
onBeforeUnmount(() => { tenantRequests.abort(); close(); });
</script>

<template>
  <main class="workspace">
    <h1>后台管理员管理<span v-if="operator"> · {{ operator }}</span></h1>
    <p>只能维护仅属于本运营商的站长账号。编辑登录名不改变站点权限；停用或重置密码后，原登录令牌失效。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <el-button v-if="!loaded && !busy" @click="run(signal => loadAccounts(signal))">重试加载</el-button>
    <section v-if="loaded" class="panel" :aria-busy="busy">
      <el-button type="primary" :disabled="busy || !!mode" @click="open('create')">新增站长</el-button>
      <p v-if="!rows.length">没有后台账号。</p>
      <div v-else class="table-scroll">
        <table aria-label="运营商后台账号">
          <thead><tr><th scope="col">登录名</th><th scope="col">角色</th><th scope="col">状态</th><th scope="col">操作</th></tr></thead>
          <tbody><tr v-for="row in rows" :key="row.id">
            <th scope="row">{{ row.username }}</th>
            <td>{{ row.role === 'OPERATOR_ADMIN' ? '运营商管理员' : '站长' }}</td>
            <td>{{ row.enabled ? '启用' : '停用' }}</td>
            <td v-if="row.manageable">
              <el-button :disabled="busy || !!mode" @click="open('rename', row)">编辑</el-button>
              <el-button :disabled="busy || !!mode" @click="open('status', row)">{{ row.enabled ? '停用' : '启用' }}</el-button>
              <el-button :disabled="busy || !!mode" @click="open('password', row)">重置密码</el-button>
            </td>
            <td v-else>只读</td>
          </tr></tbody>
        </table>
      </div>
      <el-button v-if="before" :disabled="busy || !!mode" @click="run(signal => loadAccounts(signal, true))">加载更多账号</el-button>
    </section>
    <form v-if="mode" class="panel account-form" aria-label="维护站长账号" @submit.prevent="save">
      <h2>{{ heading }}<span v-if="target"> · {{ target.username }}</span></h2>
      <label v-if="mode === 'create' || mode === 'rename'">登录名
        <input v-model="fields.username" required maxlength="64" pattern="[A-Za-z0-9_.\x2D]+" autocomplete="off" :disabled="busy" />
      </label>
      <div v-if="mode === 'create'">
        <label>初始站点
          <select v-model="fields.stationId" required :disabled="busy">
            <option disabled value="">请选择本站点</option>
            <option v-for="station in stations" :key="station.id" :value="station.id">{{ station.name }}（{{ station.id }}）</option>
          </select>
        </label>
        <el-button v-if="afterStation || !stations.length" :disabled="busy" @click="run(signal => loadStations(signal, !!afterStation))">
          {{ afterStation ? '加载更多站点' : '刷新站点' }}
        </el-button>
      </div>
      <label v-if="mode === 'create' || mode === 'password'">{{ mode === 'create' ? '初始密码' : '新密码' }}
        <input v-model="fields.password" type="password" required minlength="8" maxlength="72" autocomplete="new-password" :disabled="busy" />
      </label>
      <p v-if="mode === 'password' || (mode === 'status' && target?.enabled)">确认后，该账号须重新登录。</p>
      <label>操作原因 <textarea v-model="fields.reason" required maxlength="100" :disabled="busy" placeholder="请勿填写密码" /></label>
      <div>
        <el-button type="primary" native-type="submit" :disabled="busy">确认{{ heading }}</el-button>
        <el-button :disabled="busy" @click="close">取消</el-button>
      </div>
    </form>
  </main>
</template>

<style scoped>
.table-scroll { overflow-x: auto; margin-block: 0.8rem; }
table { width: 100%; border-collapse: collapse; }
th, td { text-align: left; padding: 0.55rem; border-bottom: 1px solid var(--el-border-color-light); }
.account-form { display: grid; gap: 0.75rem; }
.account-form label { display: grid; gap: 0.3rem; max-width: 26rem; }
</style>
