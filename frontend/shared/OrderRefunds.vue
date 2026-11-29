<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref } from "vue";
import axios from "axios";
import { api, errorText, type ResponseBody } from "./api";
import { requestId } from "./requestId";
import type { RefundHistory, RefundItem } from "./billing";
const props = defineProps<{
  orderNo: string;
  stationId?: string;
  canReview?: boolean;
  authHeaders?: () => Record<string, string>;
}>();
const emit = defineEmits<{ (e: "reviewed" | "unauthorized"): void }>();
const path =
  (props.stationId
    ? `/admin/stations/${props.stationId}/billing`
    : "/owners/orders") + `/${encodeURIComponent(props.orderNo)}/refunds`;
const key = `starcharge:refund:${props.orderNo}`;
const labels = {
  REQUESTED: "待审核",
  PROCESSING: "原路退款处理中",
  REJECTED: "已驳回",
  REFUNDED: "已退款",
};
interface Draft {
  requestId: string;
  amount: string;
  reason: string;
}
function saved(): Draft | null {
  try {
    return JSON.parse(sessionStorage.getItem(key) || "null");
  } catch {
    return null;
  }
}
const pending = ref<Draft | null>(props.stationId ? null : saved());
const amount = ref(pending.value?.amount || ""),
  reason = ref(pending.value?.reason || ""),
  notes = ref<Record<string, string>>({});
const view = ref<RefundHistory | null>(null),
  busy = ref(false),
  error = ref("");
const controller = new AbortController();
const config = () => ({
  headers: props.authHeaders?.(),
  signal: controller.signal,
});
function fail(e: unknown) {
  if (controller.signal.aborted) return;
  if (axios.isAxiosError(e) && e.response?.status === 401) emit("unauthorized");
  else error.value = errorText(e);
}
async function fetchPage(more = false) {
  const { data } = await api.get<ResponseBody<RefundHistory>>(path, {
    ...config(),
    params: { beforeId: more ? view.value?.nextBeforeId : undefined },
  });
  if (controller.signal.aborted) return;
  const next = data.data;
  if (more && view.value) next.items = [...view.value.items, ...next.items];
  view.value = next;
}
async function load(more = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    await fetchPage(more);
  } catch (e) {
    fail(e);
  } finally {
    busy.value = false;
  }
}
async function apply() {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  const body = pending.value || {
    requestId: requestId(),
    amount: String(amount.value),
    reason: reason.value.trim(),
  };
  try {
    sessionStorage.setItem(key, JSON.stringify(body));
    pending.value = body;
    await api.post(path, body, config());
    sessionStorage.removeItem(key);
    pending.value = null;
    amount.value = "";
    reason.value = "";
    await fetchPage();
  } catch (e) {
    if (
      axios.isAxiosError(e) &&
      [400, 404, 409].includes(e.response?.status ?? 0)
    ) {
      pending.value = null;
      sessionStorage.removeItem(key);
    }
    fail(e);
  } finally {
    busy.value = false;
  }
}
async function review(row: RefundItem, approve: boolean) {
  const note = notes.value[row.refundNo]?.trim();
  if (busy.value || !note) return;
  busy.value = true;
  error.value = "";
  try {
    await api.post(
      `/admin/stations/${props.stationId}/refunds/${row.refundNo}/review`,
      { approve, note },
      config(),
    );
    emit("reviewed");
    await fetchPage();
  } catch (e) {
    fail(e);
  } finally {
    busy.value = false;
  }
}
onMounted(() => load());
onBeforeUnmount(() => controller.abort());
</script>
<template>
  <section class="refunds" aria-label="订单退款">
    <h3>订单退款</h3>
    <button :disabled="busy" @click="load()">刷新退款记录</button>
    <template v-if="view"
      ><p>
        实付 ¥{{ view.paid.toFixed(2) }} · 已退 ¥{{
          view.refunded.toFixed(2)
        }}
        · 可申请 ¥{{ view.available.toFixed(2) }}
      </p>
      <p v-if="view.reserved">审核或处理中 ¥{{ view.reserved.toFixed(2) }}</p>
      <form
        v-if="!stationId && (view.available > 0 || pending)"
        @submit.prevent="apply"
      >
        <label
          >退款金额（元）<input
            v-model="amount"
            type="number"
            step="0.01"
            min="0.01"
            :max="pending ? undefined : view.available"
            required
            :disabled="!!pending || busy"
        /></label>
        <label
          >退款原因<textarea
            v-model.trim="reason"
            maxlength="200"
            required
            :disabled="!!pending || busy"
          ></textarea></label
        ><button :disabled="busy">
          {{ pending ? "重试上次申请" : "提交退款申请" }}
        </button>
      </form>
      <article v-for="row in view.items" :key="row.refundNo">
        <strong>¥{{ row.amount.toFixed(2) }} · {{ labels[row.state] }}</strong>
        <p>{{ row.reason }}</p>
        <p>退款单号 {{ row.refundNo }}</p>
        <p v-if="row.reviewNote">审核意见 {{ row.reviewNote }}</p>
        <p v-if="row.recordedAt">
          入账时间 {{ new Date(row.recordedAt).toLocaleString() }}
        </p>
        <p v-if="row.lastIssue">{{ row.lastIssue }}</p>
        <div v-if="canReview && row.state === 'REQUESTED'">
          <label
            >审核意见<textarea
              v-model.trim="notes[row.refundNo]"
              maxlength="200"
            ></textarea></label
          ><button
            :disabled="busy || !notes[row.refundNo]?.trim()"
            @click="review(row, true)"
          >
            批准退款</button
          ><button
            :disabled="busy || !notes[row.refundNo]?.trim()"
            @click="review(row, false)"
          >
            驳回申请
          </button>
        </div>
      </article>
      <button v-if="view.nextBeforeId" :disabled="busy" @click="load(true)">
        更多退款记录
      </button></template
    >
    <p v-if="error" role="alert">{{ error }}</p>
  </section>
</template>
<style scoped>
.refunds {
  margin: 20px 0;
}
.refunds form,
.refunds label {
  display: grid;
  gap: 6px;
}
.refunds form {
  gap: 12px;
}
.refunds article {
  border-top: 1px solid var(--line);
  padding: 12px 0;
  overflow-wrap: anywhere;
}
.refunds button {
  margin: 4px 8px 4px 0;
}
</style>
