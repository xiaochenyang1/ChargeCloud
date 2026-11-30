<script setup lang="ts">
import axios from "axios";
import { ElButton, ElInput } from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { requestId } from "../../shared/requestId";

interface Rule {
  version: number;
  pointsPerYuan: number;
  effectiveAt: number | null;
  publishedAt: number | null;
}
interface RulePage {
  operatorName: string;
  asOf: number;
  current: Rule;
  latestVersion: number;
  items: Rule[];
  nextBeforeVersion: number | null;
}
const props = defineProps<{ tenantId: string }>();
const base = computed(() => `/admin/operators/${props.tenantId}/point-rules`);
const page = ref<RulePage>(),
  reading = ref(false),
  saving = ref(false);
const notice = ref(""),
  error = ref("");
const draft = ref<{
  key: string;
  expected: number;
  rate: string;
  mode: string;
  start: string;
}>();
let read: AbortController | undefined, write: AbortController | undefined;
const time = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai",
  dateStyle: "medium",
  timeStyle: "medium",
});
const description = (rate: number) =>
  rate === 0 ? "暂停发分" : `每满 1 元得 ${rate} 分`;

function failure(cause: unknown) {
  error.value = errorText(cause);
  if (axios.isAxiosError(cause) && cause.response?.status === 404) {
    page.value = undefined;
    draft.value = undefined;
  }
}
async function load(more = false) {
  const previous = page.value;
  read?.abort();
  const signal = (read = new AbortController()).signal;
  reading.value = true;
  error.value = "";
  if (!more) {
    draft.value = undefined;
    page.value = undefined;
  }
  try {
    const { data } = await api.get<ResponseBody<RulePage>>(base.value, {
      signal,
      params: { beforeVersion: more ? previous?.nextBeforeVersion : undefined },
    });
    if (signal.aborted) return;
    const result = data.data;
    if (more && previous && previous.latestVersion !== result.latestVersion)
      return await load();
    page.value = {
      ...result,
      items:
        more && previous ? previous.items.concat(result.items) : result.items,
    };
  } catch (cause) {
    if (!signal.aborted) failure(cause);
  } finally {
    if (!signal.aborted) reading.value = false;
  }
}
function edit() {
  if (!page.value) return;
  notice.value = error.value = "";
  draft.value = {
    key: requestId(),
    expected: page.value.latestVersion,
    rate: String(page.value.current.pointsPerYuan),
    mode: "now",
    start: "",
  };
}
async function publish() {
  const form = draft.value;
  if (!form || saving.value) return;
  if (!/^(0|[1-9]\d{0,2})$/.test(form.rate) || Number(form.rate) > 100) {
    error.value = "每满一元的积分须为 0 至 100 的整数。";
    return;
  }
  const scheduled =
    form.mode === "later" ? Date.parse(`${form.start}+08:00`) : null;
  if (scheduled !== null && !Number.isFinite(scheduled)) {
    error.value = "请选择生效时间（北京时间）。";
    return;
  }
  const signal = (write = new AbortController()).signal;
  saving.value = true;
  error.value = "";
  try {
    const { data } = await api.post<ResponseBody<Rule>>(
      base.value,
      {
        requestId: form.key,
        expectedVersion: form.expected,
        pointsPerYuan: Number(form.rate),
        effectiveAt: scheduled,
      },
      { signal },
    );
    if (signal.aborted) return;
    notice.value = `版本 ${data.data.version} 已发布。`;
    await load();
  } catch (cause) {
    if (!signal.aborted) failure(cause);
  } finally {
    if (!signal.aborted) saving.value = false;
  }
}
watch(
  () => props.tenantId,
  () => {
    write?.abort();
    saving.value = false;
    notice.value = "";
    void load();
  },
  { immediate: true },
);
onBeforeUnmount(() => {
  read?.abort();
  write?.abort();
});
</script>
<template>
  <main class="workspace rules">
    <router-link to="/">返回运营控制台</router-link>
    <div class="heading">
      <h1>会员积分规则</h1>
      <el-button :disabled="saving || reading" @click="load()">{{
        draft ? "取消编辑并刷新" : "刷新规则"
      }}</el-button>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="notice" role="status" class="notice">{{ notice }}</p>
    <p v-if="reading" role="status">正在读取规则…</p>
    <template v-if="page">
      <section class="panel" aria-label="当前生效规则">
        <h2>{{ page.operatorName }} · 当前生效</h2>
        <p>
          <strong>{{ description(page.current.pointsPerYuan) }}</strong> ·
          {{
            page.current.version ? `版本 ${page.current.version}` : "系统默认"
          }}
        </p>
        <p class="muted">
          截至
          {{
            time.format(page.asOf)
          }}（北京时间）。只计算会员充电实付的整元，退款沿用原单版本。
        </p>
        <el-button
          v-if="!draft"
          type="primary"
          :disabled="reading || saving"
          @click="edit"
          >发布新版本</el-button
        >
      </section>
      <form v-if="draft" class="panel" @submit.prevent="publish">
        <h2>发布新版本</h2>
        <fieldset :disabled="saving">
          <label
            >每满 1 元所得积分（0–100）
            <el-input
              v-model="draft.rate"
              aria-label="每满 1 元所得积分"
              inputmode="numeric"
            />
          </label>
          <label
            >生效方式<select v-model="draft.mode">
              <option value="now">立即生效</option>
              <option value="later">指定时间</option>
            </select></label
          >
          <label v-if="draft.mode === 'later'"
            >生效时间（北京时间）<input
              type="datetime-local"
              v-model="draft.start"
              required
          /></label>
          <p class="muted">
            0 表示暂停发分。发布后不能修改或撤回，也不会改变历史积分。
          </p>
          <div class="actions">
            <el-button native-type="submit" type="primary" :disabled="saving"
              >确认发布</el-button
            >
            <el-button
              :disabled="saving"
              @click="
                draft = undefined;
                error = '';
              "
              >取消</el-button
            >
          </div>
        </fieldset>
      </form>
      <section class="panel" aria-label="发布历史">
        <h2>发布历史</h2>
        <p v-if="!page.items.length">尚未发布规则，使用系统默认规则。</p>
        <article v-for="rule in page.items" :key="rule.version">
          <strong
            >版本 {{ rule.version }} ·
            {{ description(rule.pointsPerYuan) }}</strong
          >
          <span>{{
            rule.version === page.current.version
              ? "当前生效"
              : rule.effectiveAt! > page.asOf
                ? "待生效"
                : "已替换"
          }}</span>
          <p>
            发布时间：{{ time.format(rule.publishedAt!) }} · 生效时间：{{
              time.format(rule.effectiveAt!)
            }}
          </p>
        </article>
        <el-button
          v-if="page.nextBeforeVersion"
          :disabled="reading || saving || !!draft"
          @click="load(true)"
          >更多版本</el-button
        >
      </section>
    </template>
  </main>
</template>
<style scoped>
.rules .heading,
.rules .panel {
  margin-top: 16px;
}
.rules fieldset {
  border: 0;
  margin: 0;
  padding: 0;
}
.rules label {
  display: grid;
  gap: 6px;
  max-width: 340px;
  margin: 12px 0;
}
.rules select,
.rules input {
  padding: 6px;
}
.rules article {
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.rules article span {
  margin-left: 12px;
  color: var(--muted);
}
</style>
