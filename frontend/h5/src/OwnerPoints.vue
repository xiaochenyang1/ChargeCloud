<script setup lang="ts">
import axios from "axios";
import { Button as VanButton } from "vant";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, errorText, type ResponseBody } from "../../shared/api";
import GuestLoginLink from "./GuestLoginLink.vue";
import MobilePicker from "./MobilePicker.vue";
import { ownerHeaders, ownerTokenKey } from "./orders";

interface PointAccount {
  tenantId: string;
  operatorName: string;
  balance: string;
}
interface PointEntry {
  id: string;
  tenantId: string;
  operatorName: string;
  stationName: string | null;
  orderNo: string | null;
  planName: string | null;
  planRevision: number | null;
  kind: "EARN" | "REFUND" | "MEMBERSHIP_GIFT";
  sourceNo: string;
  amount: string;
  delta: string;
  recordedAt: number;
  ruleVersion: number | null;
  pointsPerYuan: number | null;
}
interface PointPage {
  accounts: PointAccount[];
  items: PointEntry[];
  nextBeforeId: string | null;
}
const labels = {
  EARN: "充电实付",
  REFUND: "退款冲回",
  MEMBERSHIP_GIFT: "会员购买赠分",
};

const route = useRoute(),
  router = useRouter();
const tenant = computed(() =>
  typeof route.query.tenantId === "string" &&
  /^[1-9]\d*$/.test(route.query.tenantId)
    ? route.query.tenantId
    : "",
);
const filters = computed(() => ({ tenantId: tenant.value || undefined }));
const signedIn = ref(!!sessionStorage.getItem(ownerTokenKey)),
  busy = ref(false),
  error = ref("");
const accounts = ref<PointAccount[]>([]),
  rows = ref<PointEntry[]>([]),
  cursor = ref<string | null>(null);
const visibleAccounts = computed(() =>
  accounts.value.filter(
    (account) => !tenant.value || account.tenantId === tenant.value,
  ),
);
const options = computed(() => {
  const choices = accounts.value.map((account) => ({
    value: account.tenantId,
    text: account.operatorName,
  }));
  if (tenant.value && !choices.some((choice) => choice.value === tenant.value))
    choices.push({ value: tenant.value, text: "所选运营商" });
  return [{ value: "", text: "全部运营商" }, ...choices];
});
const time = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai",
  dateStyle: "medium",
  timeStyle: "medium",
});
let request: AbortController | undefined;

function clear() {
  accounts.value = [];
  rows.value = [];
  cursor.value = null;
}
async function load(more = false) {
  if (!signedIn.value || (more && (busy.value || !cursor.value))) return;
  request?.abort();
  const signal = (request = new AbortController()).signal;
  if (!more) clear();
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<PointPage>>("/owners/points", {
      headers: ownerHeaders(),
      params: { ...filters.value, beforeId: more ? cursor.value : undefined },
      signal,
    });
    if (signal.aborted) return;
    accounts.value = data.data.accounts;
    rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextBeforeId;
  } catch (cause) {
    if (signal.aborted) return;
    if (axios.isAxiosError(cause) && cause.response?.status === 401) {
      sessionStorage.removeItem(ownerTokenKey);
      signedIn.value = false;
      clear();
    } else error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
watch(tenant, () => load(), { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>
<template>
  <main class="points">
    <router-link to="/account">返回车主账户</router-link>
    <h1>我的会员积分</h1>
    <p>
      开通或续费会员，按购买时约定的固定分值赠分。充电按实付整元及原单规则计分，退款只冲回该笔充电所得。积分按运营商分别累计。
    </p>
    <GuestLoginLink
      v-if="!signedIn"
      icon="points"
      :to="{ path: '/account', query: { points: '1', ...filters } }"
      >登录查看我的积分</GuestLoginLink
    >
    <template v-else>
      <MobilePicker
        label="运营商"
        :value="tenant"
        :options="options"
        @change="
          (value) =>
            router.replace({
              path: '/points',
              query: { tenantId: value || undefined },
            })
        "
      />
      <van-button size="small" :disabled="busy" @click="load()"
        >刷新积分</van-button
      >
      <section aria-label="运营商积分余额" v-if="visibleAccounts.length">
        <h2>积分余额</h2>
        <p v-for="account in visibleAccounts" :key="account.tenantId">
          {{ account.operatorName }}：<strong>{{ account.balance }} 分</strong>
        </p>
      </section>
      <h2>积分明细</h2>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-if="busy" role="status">正在读取积分…</p>
      <p v-else-if="!error && !rows.length">当前范围暂无积分流水。</p>
      <article v-for="entry in rows" :key="entry.id">
        <header>
          <h3>{{ labels[entry.kind] }}</h3>
          <strong
            >{{ entry.kind === "REFUND" ? "" : "+"
            }}{{ entry.delta }} 分</strong
          >
        </header>
        <p>
          {{ entry.operatorName }} ·
          {{
            entry.kind === "MEMBERSHIP_GIFT"
              ? entry.planName
              : entry.stationName
          }}
        </p>
        <p v-if="entry.kind === 'MEMBERSHIP_GIFT'">
          套餐版本 {{ entry.planRevision }} · 每单固定赠分
        </p>
        <p v-else>
          原单规则：{{
            entry.ruleVersion ? `版本 ${entry.ruleVersion}` : "系统默认"
          }}
          · 每满 1 元得 {{ entry.pointsPerYuan }} 分
        </p>
        <p>
          {{ entry.kind === "REFUND" ? "退款" : "实付" }} ¥{{ entry.amount }} ·
          {{ time.format(entry.recordedAt) }}
        </p>
        <p v-if="entry.kind !== 'MEMBERSHIP_GIFT'">
          {{ entry.kind === "EARN" ? "支付单号" : "退款单号" }}：{{
            entry.sourceNo
          }}
        </p>
        <router-link
          v-if="entry.kind === 'MEMBERSHIP_GIFT'"
          :to="{
            path: `/memberships/${entry.sourceNo}`,
            query: { from: 'points', ...filters },
          }"
          >查看会员购买单：{{ entry.sourceNo }}</router-link
        >
        <router-link
          v-else
          :to="{
            path: `/orders/${entry.orderNo}`,
            query: { from: 'points', ...filters },
          }"
          >查看来源订单：{{ entry.orderNo }}</router-link
        >
      </article>
      <van-button v-if="cursor" block :disabled="busy" @click="load(true)"
        >更多积分明细</van-button
      >
    </template>
  </main>
</template>
<style scoped>
.points {
  overflow-wrap: anywhere;
}
.points article,
.points section {
  background: white;
  border: 1px solid var(--line);
  border-radius: 14px;
  padding: 14px;
  margin: 12px 0;
}
.points header {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 10px;
}
.points header h3 {
  margin: 0;
}
.points strong,
.points a {
  color: var(--brand);
}
</style>
