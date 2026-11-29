<script setup lang="ts">
import { ElButton } from "element-plus";
import { ref, onMounted, onBeforeUnmount } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import type { RefundPage } from "../../shared/billing";
const props = defineProps<{ stationId: string }>();
const emit = defineEmits<{ (e: "open", order: string): void }>();
const page = ref<RefundPage | null>(null),
  error = ref(""),
  busy = ref(false);
let request: AbortController | undefined;
async function load(more = false) {
  request?.abort();
  const signal = (request = new AbortController()).signal;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<RefundPage>>(
      `/admin/stations/${props.stationId}/refunds/pending`,
      {
        signal,
        params: { beforeId: more ? page.value?.nextBeforeId : undefined },
      },
    );
    if (signal.aborted) return;
    if (more && page.value)
      data.data.items = page.value.items.concat(data.data.items);
    page.value = data.data;
  } catch (e) {
    if (!signal.aborted) error.value = errorText(e);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
onMounted(() => load());
onBeforeUnmount(() => request?.abort());
defineExpose({ load });
</script>
<template>
  <section class="panel">
    <h2>待审核退款</h2>
    <p v-if="page && !page.items.length">本站暂无待审核退款。</p>
    <el-button
      class="refund-entry"
      v-for="row in page?.items"
      :key="row.refundNo"
      @click="emit('open', row.orderNo)"
    >
      ¥ {{ row.amount.toFixed(2) }} · {{ row.reason }}
      <br />
      {{ row.orderNo }}
    </el-button>
    <el-button v-if="page?.nextBeforeId" :disabled="busy" @click="load(true)">
      更多待审核退款
    </el-button>
    <p v-if="error" role="alert">{{ error }}</p>
  </section>
</template>
<style scoped>
.refund-entry {
  display: block;
  text-align: left;
  overflow-wrap: anywhere;
  width: 100%;
  margin: 8px 0;
}
</style>
