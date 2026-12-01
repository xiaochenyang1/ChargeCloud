<script setup lang="ts">
import axios from "axios";
import { ElButton } from "element-plus";
import { onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import type { MemberSpending } from "../../shared/wallet";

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
    <template v-if="stats">
      <dl>
        <div>
          <dt>充电实付</dt>
          <dd>¥{{ stats.chargingPaid }}（{{ stats.chargingCount }} 笔）</dd>
        </div>
        <div>
          <dt>会员购买实付</dt>
          <dd>¥{{ stats.membershipPaid }}（{{ stats.membershipCount }} 笔）</dd>
        </div>
        <div>
          <dt>成功退款</dt>
          <dd>¥{{ stats.summary.refunded }}（{{ stats.refundCount }} 笔）</dd>
        </div>
        <div>
          <dt>实付合计</dt>
          <dd>¥{{ stats.summary.paid }}</dd>
        </div>
        <div>
          <dt>优惠抵扣</dt>
          <dd>¥{{ stats.summary.discounted }}</dd>
        </div>
        <div>
          <dt>净支出</dt>
          <dd>
            <strong>¥{{ stats.summary.netPaid }}</strong>
          </dd>
        </div>
      </dl>
      <p>净支出为实付合计减去成功退款；未付订单不计实付，优惠不再扣减。</p>
    </template>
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
dl {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 9rem), 1fr));
  gap: 12px;
}
dd {
  margin: 4px 0 0;
  font-variant-numeric: tabular-nums;
}
</style>
