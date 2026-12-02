<script setup lang="ts">
import axios from "axios";
import { ElButton } from "element-plus";
import { onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import type { MemberSpending } from "../../shared/wallet";
import MemberSpendingSummary from "./MemberSpendingSummary.vue";

const props = defineProps<{ tenantId: string; ownerId: string }>();
const emit = defineEmits<{ unavailable: [message: string] }>();
const stats = ref<MemberSpending | null>(null),
  error = ref("");
let request: AbortController | undefined;

async function load() {
  request?.abort();
  const signal = (request = new AbortController()).signal;
  stats.value = null;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<MemberSpending>>(
      `/admin/operators/${encodeURIComponent(props.tenantId)}/members/${encodeURIComponent(props.ownerId)}/spending`,
      { signal },
    );
    if (!signal.aborted) stats.value = data.data;
  } catch (cause) {
    if (signal.aborted) return;
    const message = errorText(cause);
    if (
      axios.isAxiosError(cause) &&
      [401, 403, 404].includes(cause.response?.status ?? 0)
    ) {
      emit("unavailable", message);
    } else error.value = message;
  }
}
watch([() => props.tenantId, () => props.ownerId], load, { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>

<template>
  <section class="spending" :aria-label="`车主 ${ownerId} 的消费统计`">
    <h3>本运营商累计消费 · 车主 {{ ownerId }}</h3>
    <MemberSpendingSummary v-if="stats" :stats="stats" />
    <template v-else-if="error">
      <p class="error" role="alert">{{ error }}</p>
      <el-button @click="load">重试消费统计</el-button>
    </template>
    <p v-else role="status">正在读取消费统计…</p>
  </section>
</template>

<style scoped>
.spending {
  padding: 12px;
  background: var(--surface, #f6f8fa);
  border-radius: 6px;
}
h3,
p {
  margin: 0;
}
</style>
