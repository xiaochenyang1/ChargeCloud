<script setup lang="ts">
import {
  ElButton,
  ElDatePicker,
  ElDialog,
  ElForm,
  ElFormItem,
  ElMessageBox,
  ElTable,
  ElTableColumn,
} from "element-plus";
import { onMounted, ref } from "vue";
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
async function confirmChange(message: string, action: string) {
  try {
    await ElMessageBox.confirm(message, action, {
      confirmButtonText: action,
      cancelButtonText: "取消",
      type: "warning",
    });
    return true;
  } catch {
    return false;
  }
}
async function remove(v: PriceVersion) {
  if (!(await confirmChange(`删除草稿「${v.name}」？`, "删除草稿"))) return;
  void run(async () => {
    await api.delete(`${url}/${v.id}`, { params: { revision: v.revision } });
    await reload();
    notice.value = "草稿已删除。";
  });
}
async function publish(v: PriceVersion) {
  const time = effectiveAt.value;
  if (
    !(await confirmChange(
      `确认${time ? "在北京时间 " + time.replace("T", " ") : "立即"}启用「${v.name}」？发布后费率将锁定。`,
      "发布版本",
    ))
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
  <main class="workspace">
    <div class="heading">
      <div>
        <h1>站点计费</h1>
        <p>{{ station?.name }}</p>
      </div>
      <div class="actions">
        <el-button :disabled="busy" @click="init">刷新</el-button>
        <el-button
          v-if="canEdit"
          type="primary"
          :disabled="busy"
          @click="edit(null, false)"
        >
          新建计费草稿
        </el-button>
      </div>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>
    <div class="pricing-layout">
      <section class="panel">
        <h2>计费版本</h2>
        <p v-if="!rows.length">{{ busy ? "正在加载…" : "暂无计费版本。" }}</p>
        <el-button
          v-for="v in rows"
          :key="v.id"
          class="version"
          :disabled="busy"
          :aria-pressed="detail?.version.id === v.id"
          @click="run(() => show(v.id))"
        >
          <strong>{{ v.name }}</strong>
          <span>
            {{ v.versionNo ? "V" + v.versionNo + " · " : ""
            }}{{ priceStates[v.state] }}
          </span>
        </el-button>
        <el-button
          v-if="cursor"
          :disabled="busy"
          @click="run(() => list(true))"
        >
          加载更多
        </el-button>
      </section>
      <section v-if="detail" class="panel">
        <h2>{{ detail.version.name }}</h2>
        <p>
          {{ priceStates[detail.version.state] }}
          <template v-if="detail.version.effectiveAt">
            · V{{ detail.version.versionNo }} ·
            {{ detail.version.effectiveAt.replace("T", " ") }}
            生效（北京时间）
          </template>
        </p>
        <div class="table-wrap">
          <h3>分时费率（元/kWh，北京时间）</h3>
          <el-table :data="detail.periods">
            <el-table-column label="适用日期" min-width="100">
              <template #default="{ row: p }">
                {{ p.specialDate || "常规日" }}
              </template>
            </el-table-column>
            <el-table-column label="起始" min-width="100">
              <template #default="{ row: p }">{{ p.startTime }}</template>
            </el-table-column>
            <el-table-column label="时段" min-width="100">
              <template #default="{ row: p }">
                {{ bandLabels[p.band as keyof typeof bandLabels] }}
              </template>
            </el-table-column>
            <el-table-column label="电费" min-width="100">
              <template #default="{ row: p }">{{ p.electricityRate }}</template>
            </el-table-column>
            <el-table-column label="服务费" min-width="100">
              <template #default="{ row: p }">{{ p.serviceRate }}</template>
            </el-table-column>
          </el-table>
        </div>
        <template v-if="canEdit">
          <div class="actions" v-if="detail.version.state === 'DRAFT'">
            <el-button :disabled="busy" @click="edit(detail, true)">
              编辑草稿
            </el-button>
            <el-button :disabled="busy" @click="remove(detail.version)">
              删除草稿
            </el-button>
          </div>
          <div class="actions" v-else>
            <el-button :disabled="busy" @click="edit(detail, false)">
              复制为新草稿
            </el-button>
          </div>
          <el-form
            label-position="top"
            v-if="detail.version.state === 'DRAFT'"
            @submit.prevent="publish(detail.version)"
          >
            <el-form-item
              label-position="top"
              label="生效时间（北京时间，留空立即生效）"
            >
              <el-date-picker
                v-model="effectiveAt"
                type="datetime"
                format="YYYY-MM-DD HH:mm"
                value-format="YYYY-MM-DDTHH:mm"
              />
            </el-form-item>
            <el-button type="primary" :disabled="busy" native-type="submit">
              发布版本
            </el-button>
          </el-form>
        </template>
      </section>
    </div>
    <el-dialog
      v-model="editor"
      destroy-on-close
      :title="editing ? '编辑计费草稿' : '新建计费草稿'"
      width="740px"
    >
      <PriceDraftForm
        v-if="editor"
        :url="url"
        :source="source"
        :editing="editing"
        @saved="saved"
      />
    </el-dialog>
  </main>
</template>
<style scoped>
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
  background: var(--el-color-primary-light-9);
  border-color: var(--brand);
}
.version span {
  font-size: 14px;
  font-weight: 400;
}
.table-wrap {
  overflow-x: auto;
}
@media (max-width: 740px) {
  .pricing-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
