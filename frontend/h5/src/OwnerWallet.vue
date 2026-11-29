<script setup lang="ts">
import {
  Button as VanButton,
  Collapse as VanCollapse,
  CollapseItem as VanCollapseItem,
} from "vant";
import GuestLoginLink from "./GuestLoginLink.vue";
import MobilePicker from "./MobilePicker.vue";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { ownerHeaders, ownerTokenKey } from "./orders";
const labels = {
  PAYMENT: "充电实付",
  MEMBERSHIP: "会员实付",
  DISCOUNT: "优惠抵扣",
  REFUND: "原路退款",
} as const;
type Kind = keyof typeof labels;
interface Entry {
  kind: Kind;
  tenantId: string;
  operatorName: string;
  stationName: string | null;
  orderNo: string;
  amount: string;
  bookedAt: number;
  channelAt: number | null;
  referenceNo: string;
  tradeNo: string | null;
  paymentNo: string | null;
  couponName: string | null;
  couponNo: string | null;
}
interface WalletPage {
  summary: {
    paid: string;
    discounted: string;
    refunded: string;
    netPaid: string;
  };
  operators: { id: string; name: string }[];
  items: Entry[];
  nextCursor: string | null;
}
const route = useRoute(),
  router = useRouter();
const tenant = computed(() =>
  typeof route.query.tenantId === "string" &&
  /^[1-9]\d*$/.test(route.query.tenantId)
    ? route.query.tenantId
    : "",
);
const kind = computed(() =>
  typeof route.query.kind === "string" &&
  Object.prototype.hasOwnProperty.call(labels, route.query.kind)
    ? (route.query.kind as Kind)
    : "",
);
const filters = computed(() => ({
  tenantId: tenant.value || undefined,
  kind: kind.value || undefined,
}));
function filter(key: "tenantId" | "kind", value: string) {
  void router.replace({
    path: "/wallet",
    query: {
      ...filters.value,
      [key]: value || undefined,
    },
  });
}
const signedIn = ref(!!sessionStorage.getItem(ownerTokenKey)),
  busy = ref(false),
  error = ref("");
const summary = ref<WalletPage["summary"] | null>(null),
  operators = ref<WalletPage["operators"]>([]),
  rows = ref<Entry[]>([]),
  cursor = ref<string | null>(null);
const time = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hour12: false,
});
let request: AbortController | undefined;
function clearPage() {
  rows.value = [];
  summary.value = null;
  cursor.value = null;
}
async function load(more = false) {
  if (!signedIn.value || (more && (busy.value || !cursor.value))) return;
  request?.abort();
  const signal = (request = new AbortController()).signal;
  if (!more) clearPage();
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<WalletPage>>("/owners/wallet", {
      params: { ...filters.value, cursor: more ? cursor.value : undefined },
      headers: ownerHeaders(),
      signal,
    });
    if (signal.aborted) return;
    const page = data.data;
    operators.value = page.operators;
    summary.value = page.summary;
    rows.value = more ? rows.value.concat(page.items) : page.items;
    cursor.value = page.nextCursor;
  } catch (e) {
    if (signal.aborted) return;
    if (axios.isAxiosError(e) && e.response?.status === 401) {
      sessionStorage.removeItem(ownerTokenKey);
      signedIn.value = false;
      clearPage();
      operators.value = [];
    } else error.value = errorText(e);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
watch([tenant, kind], () => load(), { immediate: true });
onBeforeUnmount(() => request?.abort());
const operatorOptions = computed(() => {
  const choices = operators.value.map((operator) => ({
    value: operator.id,
    text: operator.name,
  }));
  if (tenant.value && !choices.some((choice) => choice.value === tenant.value))
    choices.unshift({ value: tenant.value, text: "所选运营商" });
  return [{ value: "", text: "全部运营商" }, ...choices];
});
const kindOptions = [
  { value: "", text: "全部类型" },
  ...Object.entries(labels).map(([value, text]) => ({ value, text })),
];
const expanded = ref<string[]>([]);
</script>
<template>
  <main class="wallet">
    <router-link to="/account">返回车主账户</router-link>
    <header>
      <h1>我的钱包</h1>
      <van-button v-if="signedIn" :disabled="busy" @click="load()">
        刷新
      </van-button>
    </header>
    <GuestLoginLink
      v-if="!signedIn"
      icon="balance-o"
      :to="{ path: '/account', query: { wallet: '1', ...filters } }"
    >
      登录车主账户查看钱包
    </GuestLoginLink>
    <template v-else>
      <div class="operator-filter">
        <span>运营商</span>
        <MobilePicker
          label="运营商"
          :value="tenant"
          :options="operatorOptions"
          @change="filter('tenantId', $event)"
        />
      </div>
      <section v-if="summary" class="summary" aria-label="所选运营商累计金额">
        <h2>累计净支出（元）</h2>
        <strong>{{ summary.netPaid }}</strong>
        <dl>
          <div>
            <dt>实付（元）</dt>
            <dd>{{ summary.paid }}</dd>
          </div>
          <div>
            <dt>优惠（元）</dt>
            <dd>{{ summary.discounted }}</dd>
          </div>
          <div>
            <dt>退款（元）</dt>
            <dd>{{ summary.refunded }}</dd>
          </div>
        </dl>
      </section>
      <div class="list-heading">
        <h2>交易明细</h2>
        <MobilePicker
          label="交易类型"
          :value="kind"
          :options="kindOptions"
          @change="filter('kind', $event)"
        />
      </div>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
      <p v-if="busy" role="status">正在读取交易明细…</p>
      <p v-else-if="!rows.length && !error">当前范围暂无交易明细。</p>
      <article v-for="e in rows" :key="`${e.kind}-${e.referenceNo}`">
        <header>
          <h3>{{ labels[e.kind] }}</h3>
          <b :class="e.kind.toLowerCase()">
            {{
              e.kind === "PAYMENT" || e.kind === "MEMBERSHIP"
                ? "−"
                : e.kind === "REFUND"
                  ? "+"
                  : ""
            }}¥{{ e.amount }}
          </b>
        </header>
        <p>
          {{ e.operatorName }}
          <template v-if="e.stationName">· {{ e.stationName }}</template>
        </p>
        <p class="muted">{{ time.format(e.bookedAt) }} 入账</p>
        <van-collapse v-model="expanded">
          <van-collapse-item
            title="流水信息"
            :name="`${e.kind}-${e.referenceNo}`"
          >
            <dl>
              <dt>
                {{
                  e.kind === "REFUND"
                    ? "退款单号"
                    : e.kind === "PAYMENT" || e.kind === "MEMBERSHIP"
                      ? "支付单号"
                      : "账单号"
                }}
              </dt>
              <dd>{{ e.referenceNo }}</dd>
              <template v-if="e.kind === 'REFUND' && e.paymentNo">
                <dt>原支付单号</dt>
                <dd>{{ e.paymentNo }}</dd>
              </template>
              <template v-if="e.tradeNo">
                <dt>支付宝交易号</dt>
                <dd>{{ e.tradeNo }}</dd>
              </template>
              <template v-if="e.channelAt != null">
                <dt>渠道确认时间</dt>
                <dd>{{ time.format(e.channelAt) }}</dd>
              </template>
              <template v-if="e.couponName">
                <dt>使用优惠券</dt>
                <dd>{{ e.couponName }}</dd>
              </template>
              <template v-if="e.couponNo">
                <dt>优惠券编号</dt>
                <dd>{{ e.couponNo }}</dd>
              </template>
            </dl>
          </van-collapse-item>
        </van-collapse>
        <router-link
          :to="{
            path:
              e.kind === 'MEMBERSHIP'
                ? `/memberships/${e.orderNo}`
                : `/orders/${e.orderNo}`,
            query: { from: 'wallet', ...filters },
          }"
        >
          查看原订单
        </router-link>
      </article>
      <van-button
        v-if="cursor"
        class="more"
        :disabled="busy"
        @click="load(true)"
      >
        加载更多
      </van-button>
    </template>
  </main>
</template>
<style scoped>
.wallet {
  max-width: 560px;
  margin: auto;
  padding: 26px 18px 50px;
  color: var(--ink);
}
a {
  color: var(--brand);
}
header,
.list-heading {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
}
h1 {
  margin: 22px 0;
}
h2,
h3 {
  font-size: 1.05rem;
  margin: 0;
}
.summary {
  margin: 16px 0 24px;
  background: #273343;
  color: white;
  border-radius: 14px;
  padding: 20px;
}
.summary h2 {
  font-weight: 500;
  font-size: 0.9rem;
}
.summary strong {
  display: block;
  font-size: 2rem;
  line-height: 1.4;
  margin: 3px 0 14px;
}
.summary dl {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  border-top: 1px solid #546475;
  padding-top: 12px;
  margin: 0;
}
.summary dl div {
  flex: 1;
  min-width: 90px;
}
dd {
  margin: 4px 0;
}
.summary dt {
  font-size: 0.83rem;
  color: #e0e5ed;
}
.summary,
article {
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
article {
  background: white;
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 16px;
  margin: 10px 0;
}
article p {
  margin: 7px 0;
}
.muted {
  font-size: 0.88rem;
}
.refund {
  color: #086553;
}
.more {
  width: 100%;
}
</style>
