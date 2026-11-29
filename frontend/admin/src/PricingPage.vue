<script setup lang="ts">
import { onMounted, ref } from "vue";
import { ElDialog } from "element-plus";
import "element-plus/es/components/dialog/style/css";
import {
  api,
  errorText,
  type AdminStation,
  type Operator,
  type ResponseBody,
} from "../../shared/api";
import {
  bandLabels,
  priceStates,
  type PriceDetail,
  type PriceVersion,
} from "../../shared/pricing";
import PriceDraftForm from "./PriceDraftForm.vue";
const props = defineProps<{ stationId: string }>();
const stationUrl = `/admin/stations/${props.stationId}`,
  url = `${stationUrl}/price-rules`;
const station = ref<AdminStation | null>(null),
  canEdit = ref(false);
const rows = ref<PriceVersion[]>([]),
  cursor = ref<string | null>(null),
  detail = ref<PriceDetail | null>(null);
const busy = ref(false),
  error = ref(""),
  notice = ref(""),
  effectiveAt = ref("");
const editor = ref(false),
  editing = ref(false),
  source = ref<PriceDetail | null>(null);
async function run(action: () => Promise<void>) {
  busy.value = true;
  error.value = "";
  notice.value = "";
  try {
    await action();
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
async function list(more = false) {
  const { data } = await api.get<
    ResponseBody<{ items: PriceVersion[]; nextBeforeId: string | null }>
  >(url, { params: { beforeId: more ? cursor.value : undefined } });
  rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
  cursor.value = data.data.nextBeforeId;
}
async function show(id: string) {
  detail.value = (
    await api.get<ResponseBody<PriceDetail>>(`${url}/${id}`)
  ).data.data;
  effectiveAt.value = "";
}
async function reload(id?: string) {
  await list();
  const selectId = id || rows.value[0]?.id;
  if (selectId) await show(selectId);
  else detail.value = null;
}
function init() {
  return run(async () => {
    const [info, access] = await Promise.all([
      api.get<ResponseBody<AdminStation>>(stationUrl),
      api.get<ResponseBody<{ managedOperators: Operator[] }>>("/admin/me"),
    ]);
    station.value = info.data.data;
    canEdit.value = access.data.data.managedOperators.some(
      (t) => t.id === info.data.data.tenantId,
    );
    await reload();
  });
}
function edit(initial: PriceDetail | null, update: boolean) {
  source.value = initial;
  editing.value = update;
  editor.value = true;
}
function saved(id: string) {
  editor.value = false;
  void run(async () => {
    await reload(id);
    notice.value = "草稿已保存。";
  });
}
function remove(v: PriceVersion) {
  if (!window.confirm(`删除草稿「${v.name}」？`)) return;
  void run(async () => {
    await api.delete(`${url}/${v.id}`, { params: { revision: v.revision } });
    await reload();
    notice.value = "草稿已删除。";
  });
}
function publish(v: PriceVersion) {
  const time = effectiveAt.value;
  if (
    !window.confirm(
      `确认${time ? "在北京时间 " + time.replace("T", " ") : "立即"}启用「${v.name}」？发布后费率将锁定。`,
    )
  )
    return;
  void run(async () => {
    await api.post(
      `${url}/${v.id}/publication`,
      { effectiveAt: time ? time + ":00" : null },
      { params: { revision: v.revision } },
    );
    await reload(v.id);
    notice.value = "计费版本已发布。";
  });
}
onMounted(init);
</script>
<template>
  <header class="top">
    <div class="brand">
      <span class="mark" aria-hidden="true">ϟ</span> 星能充
      <small>运营管理</small>
    </div>
    <router-link to="/">返回站点管理</router-link>
  </header>
  <main class="workspace">
    <div class="heading">
      <div>
        <h1>站点计费</h1>
        <p>{{ station?.name }}</p>
      </div>
      <div class="actions">
        <button :disabled="busy" @click="init">刷新</button
        ><button
          v-if="canEdit"
          class="primary"
          :disabled="busy"
          @click="edit(null, false)"
        >
          新建计费草稿
        </button>
      </div>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>
    <div class="pricing-layout">
      <section class="panel">
        <h2>计费版本</h2>
        <p v-if="!rows.length">{{ busy ? "正在加载…" : "暂无计费版本。" }}</p>
        <button
          v-for="v in rows"
          :key="v.id"
          class="version"
          :disabled="busy"
          :aria-pressed="detail?.version.id === v.id"
          @click="run(() => show(v.id))"
        >
          <strong>{{ v.name }}</strong
          ><span
            >{{ v.versionNo ? "V" + v.versionNo + " · " : ""
            }}{{ priceStates[v.state] }}</span
          >
        </button>
        <button v-if="cursor" :disabled="busy" @click="run(() => list(true))">
          加载更多
        </button>
      </section>
      <section v-if="detail" class="panel">
        <h2>{{ detail.version.name }}</h2>
        <p>
          {{ priceStates[detail.version.state]
          }}<template v-if="detail.version.effectiveAt">
            · V{{ detail.version.versionNo }} ·
            {{
              detail.version.effectiveAt.replace("T", " ")
            }}
            生效（北京时间）</template
          >
        </p>
        <div class="table-wrap">
          <table>
            <caption>
              分时费率（元/kWh，北京时间）
            </caption>
            <thead>
              <tr>
                <th>适用日期</th>
                <th>起始</th>
                <th>时段</th>
                <th>电费</th>
                <th>服务费</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="p in detail.periods"
                :key="`${p.specialDate}/${p.startTime}`"
              >
                <td>{{ p.specialDate || "常规日" }}</td>
                <td>{{ p.startTime }}</td>
                <td>{{ bandLabels[p.band] }}</td>
                <td>{{ p.electricityRate }}</td>
                <td>{{ p.serviceRate }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <template v-if="canEdit"
          ><div class="actions" v-if="detail.version.state === 'DRAFT'">
            <button :disabled="busy" @click="edit(detail, true)">
              编辑草稿</button
            ><button :disabled="busy" @click="remove(detail.version)">
              删除草稿
            </button>
          </div>
          <div class="actions" v-else>
            <button :disabled="busy" @click="edit(detail, false)">
              复制为新草稿
            </button>
          </div>
          <form
            v-if="detail.version.state === 'DRAFT'"
            @submit.prevent="publish(detail.version)"
          >
            <label
              >生效时间（北京时间，留空立即生效）<input
                type="datetime-local"
                v-model="effectiveAt" /></label
            ><button class="primary" :disabled="busy">发布版本</button>
          </form></template
        >
      </section>
    </div>
    <el-dialog
      v-model="editor"
      destroy-on-close
      :title="editing ? '编辑计费草稿' : '新建计费草稿'"
      width="740px"
      ><PriceDraftForm
        v-if="editor"
        :url="url"
        :source="source"
        :editing="editing"
        @saved="saved"
    /></el-dialog>
  </main>
</template>
<style scoped>
.top a {
  color: white;
}
.heading p {
  margin: 4px 0 0;
}
.pricing-layout {
  display: grid;
  grid-template-columns: minmax(230px, 1fr) minmax(0, 2fr);
  gap: 16px;
  align-items: start;
}
.version {
  display: grid;
  text-align: left;
  gap: 4px;
  width: 100%;
  margin-bottom: 8px;
  overflow-wrap: anywhere;
}
.version[aria-pressed="true"] {
  background: #edf6f1;
  border-color: var(--brand);
}
.version span,
caption {
  font-size: 14px;
  font-weight: 400;
}
.table-wrap {
  overflow-x: auto;
}
table {
  width: 100%;
  border-collapse: collapse;
  text-align: left;
}
caption {
  text-align: left;
  padding-bottom: 8px;
}
th,
td {
  padding: 8px 5px;
  border-bottom: 1px solid var(--line);
  white-space: nowrap;
}
@media (max-width: 740px) {
  .pricing-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
