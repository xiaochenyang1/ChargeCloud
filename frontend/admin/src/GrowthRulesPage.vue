<script setup lang="ts">
import { ElButton, ElForm, ElFormItem, ElInput } from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { requestId } from "../../shared/requestId";
interface GrowthRule {
  version: number;
  growthPerYuan: number;
  publishedAt: number | null;
}
interface GrowthSettings {
  tenantId: string;
  operatorName: string;
  current: GrowthRule;
}
const props = defineProps<{ tenantId: string }>();
const settings = ref<GrowthSettings | null>(null),
  rate = ref(""),
  busy = ref(false),
  error = ref(""),
  notice = ref("");
const path = computed(() => `/admin/operators/${props.tenantId}/growth-rules`);
const changed = computed(
  () =>
    settings.value !== null &&
    rate.value !== String(settings.value.current.growthPerYuan),
);
let active: AbortController | undefined,
  retry: { version: number; rate: number; id: string } | undefined;
function begin() {
  active?.abort();
  busy.value = true;
  error.value = "";
  return (active = new AbortController()).signal;
}
function fail(cause: unknown) {
  error.value = errorText(cause);
  if (axios.isAxiosError(cause) && cause.response?.status === 404) {
    settings.value = null;
    rate.value = "";
    retry = undefined;
  }
}
async function load() {
  const signal = begin();
  try {
    const { data } = await api.get<ResponseBody<GrowthSettings>>(path.value, {
      signal,
    });
    if (signal.aborted) return;
    settings.value = data.data;
    rate.value = String(data.data.current.growthPerYuan);
    retry = undefined;
  } catch (cause) {
    if (!signal.aborted) fail(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
function reload() {
  if (changed.value && !window.confirm("放弃尚未发布的修改并读取最新规则？"))
    return;
  notice.value = "";
  void load();
}
watch(
  () => props.tenantId,
  () => {
    settings.value = null;
    rate.value = "";
    notice.value = "";
    retry = undefined;
    void load();
  },
  { immediate: true },
);
onBeforeUnmount(() => active?.abort());
async function publish() {
  if (!settings.value || busy.value || !changed.value) return;
  const value = Number(rate.value),
    expected = settings.value.current.version;
  notice.value = "";
  if (!/^(0|[1-9]\d{0,2})$/.test(rate.value) || value > 100) {
    error.value = "请填写 0 至 100 的整数。";
    return;
  }
  if (
    value === 0 &&
    !window.confirm("暂停后，新确认的充电实付不再获得成长值。确定暂停？")
  )
    return;
  if (!retry || retry.version !== expected || retry.rate !== value)
    retry = { version: expected, rate: value, id: requestId() };
  const signal = begin();
  try {
    const { data } = await api.put<ResponseBody<GrowthRule>>(
      path.value,
      { requestId: retry.id, expectedVersion: expected, growthPerYuan: value },
      { signal },
    );
    if (signal.aborted) return;
    settings.value = { ...settings.value, current: data.data };
    rate.value = String(data.data.growthPerYuan);
    retry = undefined;
    notice.value = `已发布成长值规则（版本 ${data.data.version}）。`;
    await load();
  } catch (cause) {
    if (!signal.aborted) fail(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
</script>
<template>
  <main class="workspace">
    <router-link to="/">返回运营后台</router-link>
    <div class="heading">
      <h1>会员成长值规则</h1>
      <el-button :disabled="busy" @click="reload">读取最新规则</el-button>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="busy" role="status">正在处理成长值规则…</p>
    <el-form
      v-if="settings"
      class="panel"
      label-position="top"
      @submit.prevent="publish"
    >
      <h2>{{ settings.operatorName }}</h2>
      <p>
        {{
          !settings.current.version
            ? "尚未配置，不发放成长值"
            : `当前版本 ${settings.current.version} · ${settings.current.growthPerYuan ? `每满 1 元得 ${settings.current.growthPerYuan} 成长值` : "已暂停发放"}`
        }}
      </p>
      <p>
        按每笔充电实付的整元计算，无需购买会员套餐。修改只影响新确认的付款；退款始终按原单规则扣回，不改变积分。
      </p>
      <el-form-item label="每满 1 元的成长值"
        ><el-input
          v-model="rate"
          inputmode="numeric"
          maxlength="3"
          :disabled="busy"
      /></el-form-item>
      <p>输入 0–100 的整数，0 表示暂停。</p>
      <el-button
        type="primary"
        native-type="submit"
        :disabled="busy || !changed"
        >发布成长值规则</el-button
      >
    </el-form>
  </main>
</template>
