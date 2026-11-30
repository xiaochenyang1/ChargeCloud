<script setup lang="ts">
import { ElButton, ElForm, ElFormItem, ElInput } from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import type { LevelGuide } from "../../shared/membershipLevels";
import { requestId } from "../../shared/requestId";

const props = defineProps<{ tenantId: string }>();
interface Draft {
  key: number;
  name: string;
  growth: string;
  description: string;
}
const guide = ref<LevelGuide | null>(null),
  draft = ref<Draft[]>([]);
const reading = ref(false),
  saving = ref(false),
  error = ref(""),
  notice = ref("");
const busy = computed(() => reading.value || saving.value);
const path = computed(
  () => `/admin/operators/${props.tenantId}/membership-levels`,
);
let read: AbortController | undefined,
  write: AbortController | undefined,
  sequence = 0;
let retry: { body: string; id: string } | undefined;
const payload = computed(() =>
  draft.value.map((row) => ({
    name: row.name.trim(),
    minGrowth: Number(row.growth),
    description: row.description.trim(),
  })),
);
const dirty = computed(
  () =>
    !!guide.value &&
    (draft.value.length !== guide.value.levels.length ||
      draft.value.some((row, index) => {
        const saved = guide.value!.levels[index];
        return (
          row.name !== saved.name ||
          row.growth !== String(saved.minGrowth) ||
          row.description !== saved.description
        );
      })),
);

function install(value: LevelGuide) {
  guide.value = value;
  draft.value = value.levels.map((row) => ({
    key: ++sequence,
    name: row.name,
    growth: String(row.minGrowth),
    description: row.description,
  }));
  retry = undefined;
}
function report(cause: unknown) {
  error.value = errorText(cause);
  if (axios.isAxiosError(cause) && cause.response?.status === 404) {
    guide.value = null;
    draft.value = [];
    retry = undefined;
  }
}
async function load() {
  read?.abort();
  const signal = (read = new AbortController()).signal;
  reading.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<LevelGuide>>(path.value, {
      signal,
    });
    if (!signal.aborted) install(data.data);
  } catch (cause) {
    if (!signal.aborted) report(cause);
  } finally {
    if (!signal.aborted) reading.value = false;
  }
}
function reload() {
  if (dirty.value && !window.confirm("放弃尚未发布的编辑，读取最新版本？"))
    return;
  notice.value = "";
  void load();
}
watch(
  () => props.tenantId,
  () => {
    write?.abort();
    saving.value = false;
    retry = undefined;
    guide.value = null;
    draft.value = [];
    notice.value = "";
    void load();
  },
  { immediate: true },
);
onBeforeUnmount(() => {
  read?.abort();
  write?.abort();
});
function add() {
  draft.value.push({
    key: ++sequence,
    name: "",
    growth: draft.value.length ? "" : "0",
    description: "",
  });
}
function move(index: number, offset: number) {
  const [row] = draft.value.splice(index, 1);
  draft.value.splice(index + offset, 0, row);
}
function validate() {
  const names = new Set<string>();
  for (const [index, row] of draft.value.entries()) {
    const name = row.name.trim().toLowerCase(),
      description = row.description.trim(),
      value = Number(row.growth);
    if (!name || name.length > 32 || names.has(name))
      return `第 ${index + 1} 级名称不能为空、重复或超过 32 个字符。`;
    names.add(name);
    if (!description || description.length > 200)
      return `请填写第 ${index + 1} 级说明（最多 200 个字符）。`;
    if (
      !/^\d{1,10}$/.test(row.growth) ||
      value > 1000000000 ||
      (index === 0
        ? value !== 0
        : value <= Number(draft.value[index - 1].growth))
    )
      return "首级成长值门槛须为 0，后续须为严格递增的整数，最高 1000000000。";
  }
  return "";
}
async function publish() {
  if (!guide.value || !dirty.value || busy.value) return;
  notice.value = "";
  error.value = validate();
  if (error.value) return;
  if (
    !draft.value.length &&
    !window.confirm(
      "撤回后，车主将看不到本运营商的等级说明和个人等级；成长值会保留。确定撤回？",
    )
  )
    return;
  const body = {
    expectedRevision: guide.value.revision,
    levels: payload.value,
  };
  const signature = JSON.stringify(body);
  if (retry?.body !== signature) retry = { body: signature, id: requestId() };
  const signal = (write = new AbortController()).signal;
  saving.value = true;
  try {
    const { data } = await api.put<ResponseBody<LevelGuide>>(
      path.value,
      { ...body, requestId: retry.id },
      { signal },
    );
    if (signal.aborted) return;
    install(data.data);
    notice.value = `已${body.levels.length ? "发布" : "撤回"}等级说明（版本 ${data.data.revision}）。`;
    await load();
  } catch (cause) {
    if (!signal.aborted) report(cause);
  } finally {
    if (!signal.aborted) saving.value = false;
  }
}
</script>
<template>
  <main class="workspace">
    <router-link to="/">返回运营后台</router-link>
    <div class="heading">
      <h1>会员等级配置</h1>
      <el-button :disabled="busy" @click="reload">读取最新版本</el-button>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>
    <p v-if="reading" role="status">正在读取等级说明…</p>
    <el-form
      v-if="guide"
      class="panel"
      label-position="top"
      @submit.prevent="publish"
    >
      <h2>{{ guide.operatorName }}</h2>
      <p>
        {{
          guide.revision
            ? `当前版本 ${guide.revision} · ${guide.levels.length ? "已公开" : "已撤回"}`
            : "尚未发布等级说明"
        }}
      </p>
      <p>
        车主将按下列顺序看到整组等级。首级门槛为
        0，后续严格递增。发布后，车主按新门槛查看个人等级；不改变成长值、积分或付费权益。
      </p>
      <fieldset v-for="(row, index) in draft" :key="row.key" :disabled="busy">
        <legend>第 {{ index + 1 }} 级</legend>
        <el-form-item label="等级名称"
          ><el-input
            v-model="row.name"
            maxlength="32"
            required
            :disabled="busy"
        /></el-form-item>
        <el-form-item label="成长值门槛"
          ><el-input
            v-model="row.growth"
            inputmode="numeric"
            required
            :disabled="busy"
        /></el-form-item>
        <el-form-item label="等级说明"
          ><el-input
            v-model="row.description"
            type="textarea"
            maxlength="200"
            required
            :disabled="busy"
        /></el-form-item>
        <div class="actions">
          <el-button :disabled="busy || index === 0" @click="move(index, -1)"
            >上移</el-button
          ><el-button
            :disabled="busy || index === draft.length - 1"
            @click="move(index, 1)"
            >下移</el-button
          ><el-button :disabled="busy" @click="draft.splice(index, 1)"
            >移除</el-button
          >
        </div>
      </fieldset>
      <div class="actions">
        <el-button :disabled="busy || draft.length >= 20" @click="add"
          >添加等级</el-button
        ><el-button
          native-type="submit"
          type="primary"
          :disabled="busy || !dirty"
          >{{ draft.length ? "发布等级说明" : "撤回公开说明" }}</el-button
        >
      </div>
    </el-form>
  </main>
</template>
<style scoped>
fieldset {
  min-width: 0;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 1rem;
  margin: 1rem 0;
}
</style>
