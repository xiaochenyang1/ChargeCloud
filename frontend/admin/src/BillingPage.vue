<script setup lang="ts">
import {
  ElButton,
  ElDatePicker,
  ElForm,
  ElFormItem,
  ElInput,
  ElOption,
  ElSelect,
} from "element-plus";
import { ref, watch, onBeforeUnmount } from "vue";
import { useRoute } from "vue-router";
import { api, errorText, type ResponseBody } from "../../shared/api";
import {
  evidenceKinds,
  type EvidenceKind,
  type BillingOrder,
  type BillReview,
} from "../../shared/billing";
import OrderRefunds from "../../shared/OrderRefunds.vue";
import PendingRefunds from "./PendingRefunds.vue";
import IssueCoupon from "./IssueCoupon.vue";
import ChargeBill from "../../shared/ChargeBill.vue";
const route = useRoute();
const props = defineProps<{ stationId: string }>();
const queue = ref<InstanceType<typeof PendingRefunds> | null>(null);
const rows = ref<BillingOrder[]>([]),
  view = ref<BillReview | null>(null),
  cursor = ref<string | null>(null),
  error = ref(""),
  busy = ref(false),
  saving = ref(false),
  selected = ref("");
const form = ref({
  kind: "READING" as EvidenceKind,
  time: "",
  meter: "",
  source: "",
});
let listRequest: AbortController | undefined,
  detailRequest: AbortController | undefined;
const path = () => `/admin/stations/${props.stationId}/billing`;
function localTime(ms: number | null) {
  if (ms == null) return "";
  const d = new Date(ms);
  return new Date(ms - d.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, -1);
}
function apply(data: BillReview) {
  view.value = data;
  const order = data.detail.order;
  form.value = {
    kind: order.reviewKind || "READING",
    time: localTime(order.reviewAt),
    meter: "",
    source: "",
  };
  rows.value = rows.value.map((r) => (r.orderNo === order.orderNo ? order : r));
}
async function load(more = false) {
  listRequest?.abort();
  const signal = (listRequest = new AbortController()).signal;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<
      ResponseBody<{ items: BillingOrder[]; nextBeforeId: string | null }>
    >(path(), {
      params: { beforeId: more ? cursor.value : undefined },
      signal,
    });
    if (signal.aborted) return;
    rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextBeforeId;
  } catch (e) {
    if (!signal.aborted) error.value = errorText(e);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
async function open(order: string) {
  detailRequest?.abort();
  const signal = (detailRequest = new AbortController()).signal;
  selected.value = order;
  view.value = null;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<BillReview>>(
      `${path()}/${order}`,
      { signal },
    );
    if (!signal.aborted) apply(data.data);
  } catch (e) {
    if (!signal.aborted) error.value = errorText(e);
  }
}
async function submit() {
  if (!view.value || saving.value) return;
  const at = new Date(form.value.time).getTime();
  if (!form.value.time || !Number.isFinite(at)) {
    error.value = "请选择有效的读数时间。";
    return;
  }
  const number = selected.value;
  const station = props.stationId;
  saving.value = true;
  error.value = "";
  try {
    const f = form.value;
    const { data } = await api.post<ResponseBody<BillReview>>(
      `${path()}/${number}/evidence`,
      {
        kind: f.kind,
        at,
        meterKwh: f.kind === "EXCLUDE" ? null : f.meter,
        sourceNote: f.source,
      },
    );
    if (selected.value === number && station === props.stationId)
      apply(data.data);
  } catch (e) {
    if (selected.value === number && station === props.stationId)
      error.value = errorText(e);
  } finally {
    saving.value = false;
  }
}
watch(
  () => [props.stationId, route.query.order],
  () => {
    detailRequest?.abort();
    view.value = null;
    selected.value = "";
    rows.value = [];
    cursor.value = null;
    void load();
    if (typeof route.query.order === "string") void open(route.query.order);
  },
  { immediate: true },
);
onBeforeUnmount(() => {
  detailRequest?.abort();
  listRequest?.abort();
});
const labels: Record<string, string> = {
  AWAITING_REVIEW: "待核账",
  PENDING_PAYMENT: "待支付",
  COMPLETED: "已完成",
};
</script>
<template>
  <main class="workspace">
    <div class="heading">
      <h1>订单核账</h1>
      <el-button
        :disabled="busy || saving"
        @click="
          load();
          queue?.load();
          if (selected) open(selected);
        "
      >
        刷新
      </el-button>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <PendingRefunds
      ref="queue"
      :key="stationId"
      :station-id="stationId"
      @open="open"
    />
    <div class="billing-layout">
      <section class="panel">
        <h2>已结束订单</h2>
        <p v-if="!rows.length">
          {{ busy ? "正在读取订单…" : "本站暂无已结束订单。" }}
        </p>
        <el-button
          v-for="row in rows"
          :key="row.id"
          class="order-button"
          :aria-pressed="selected === row.orderNo"
          :disabled="saving"
          @click="open(row.orderNo)"
        >
          <strong>
            {{ row.deviceCode }} · {{ row.gunNo }} 号枪 ·
            {{ labels[row.state] || row.state }}
          </strong>
          <span>{{ row.orderNo }}</span>
        </el-button>
        <el-button v-if="cursor" :disabled="busy" @click="load(true)">
          加载更多
        </el-button>
      </section>
      <section v-if="view" class="panel">
        <h2>{{ view.detail.order.stationName }}</h2>
        <p>{{ view.detail.order.orderNo }}</p>
        <ChargeBill :detail="view.detail" />
        <OrderRefunds
          v-if="view.detail.bill?.paymentNo"
          :key="view.detail.order.orderNo"
          :order-no="view.detail.order.orderNo"
          :station-id="stationId"
          :can-review="view.canReview"
          @reviewed="queue?.load()"
        />
        <IssueCoupon
          v-if="view.canReview"
          :key="view.detail.order.orderNo"
          :station-id="stationId"
          :order-no="view.detail.order.orderNo"
        />
        <el-form
          label-position="top"
          v-if="
            view.canReview &&
            view.detail.order.issue &&
            view.detail.order.reviewKind
          "
          @submit.prevent="submit"
        >
          <h3>补录与复核</h3>
          <el-form-item label-position="top" label="记录类型">
            <el-select v-model="form.kind">
              <el-option
                v-for="(label, k) in evidenceKinds"
                :key="k"
                :value="k"
                :label="label"
              />
            </el-select>
          </el-form-item>
          <el-form-item label-position="top" label="读数时间">
            <el-date-picker
              v-model="form.time"
              type="datetime"
              format="YYYY-MM-DD HH:mm:ss.SSS"
              value-format="YYYY-MM-DDTHH:mm:ss.SSS"
              :clearable="false"
            />
          </el-form-item>
          <el-form-item
            label-position="top"
            label="累计电表读数（kWh）"
            v-if="form.kind !== 'EXCLUDE'"
          >
            <el-input
              v-model="form.meter"
              required
              type="number"
              min="0"
              step="0.001"
            />
          </el-form-item>
          <el-form-item label-position="top" label="原始依据">
            <el-input
              v-model.trim="form.source"
              required
              maxlength="300"
              placeholder="填写设备记录编号及核对情况"
              type="textarea"
            />
          </el-form-item>
          <el-button type="primary" :disabled="saving" native-type="submit">
            提交依据并复核
          </el-button>
        </el-form>
        <section v-if="view.history.length">
          <h3>复核记录</h3>
          <article v-for="(entry, i) in view.history" :key="i">
            <strong>
              {{ entry.reviewer }} · {{ evidenceKinds[entry.kind] }}
            </strong>
            <p>
              {{ new Date(entry.at).toLocaleString() }} ·
              {{
                entry.meterKwh == null ? "排除采样" : entry.meterKwh + " kWh"
              }}
            </p>
            <p>{{ entry.sourceNote }}</p>
          </article>
        </section>
      </section>
    </div>
  </main>
</template>
<style scoped>
.billing-layout {
  display: grid;
  grid-template-columns: minmax(240px, 1fr) minmax(300px, 2fr);
  gap: 20px;
  align-items: start;
}
.order-button {
  display: grid;
  text-align: left;
  width: 100%;
  gap: 6px;
  margin: 8px 0;
  overflow-wrap: anywhere;
}
.order-button[aria-pressed="true"] {
  border-color: var(--brand);
}
form {
  display: grid;
  gap: 12px;
  margin: 22px 0;
}
.panel p {
  overflow-wrap: anywhere;
}
@media (max-width: 760px) {
  .billing-layout {
    grid-template-columns: 1fr;
  }
}
</style>
