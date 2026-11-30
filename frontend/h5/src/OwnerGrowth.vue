<script setup lang="ts">
import { Button as VanButton } from "vant";
import axios from "axios";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { ownerHeaders, ownerTokenKey } from "./orders";
import GuestLoginLink from "./GuestLoginLink.vue";
import MobilePicker from "./MobilePicker.vue";
interface GrowthAccount {
  tenantId: string;
  operatorName: string;
  balance: string;
}
interface GrowthEntry {
  id: string;
  tenantId: string;
  operatorName: string;
  stationName: string;
  orderNo: string;
  sourceNo: string;
  amount: string;
  delta: string;
  kind: "EARN" | "REFUND";
  growthPerYuan: number;
  ruleVersion: number;
  recordedAt: number;
}
interface GrowthPage {
  accounts: GrowthAccount[];
  items: GrowthEntry[];
  nextBeforeId: string | null;
}
const route = useRoute(),
  router = useRouter();
const scope = computed(() => {
  const value = route.query.tenantId;
  return value === undefined
    ? ""
    : typeof value === "string" && /^[1-9]\d{0,18}$/.test(value)
      ? value
      : null;
});
const filters = computed(() => ({ tenantId: scope.value || undefined }));
const signedIn = ref(!!sessionStorage.getItem(ownerTokenKey)),
  busy = ref(false),
  error = ref("");
const accounts = ref<GrowthAccount[]>([]),
  rows = ref<GrowthEntry[]>([]),
  cursor = ref<string | null>(null);
const visible = computed(() =>
  accounts.value.filter(
    (account) => !scope.value || account.tenantId === scope.value,
  ),
);
const options = computed(() => {
  const list = accounts.value.map((account) => ({
    value: account.tenantId,
    text: account.operatorName,
  }));
  if (scope.value && !list.some((item) => item.value === scope.value))
    list.push({ value: scope.value, text: "所选运营商" });
  return [{ value: "", text: "全部运营商" }, ...list];
});
const time = new Intl.DateTimeFormat("zh-CN", {
  dateStyle: "medium",
  timeStyle: "short",
  timeZone: "Asia/Shanghai",
});
let request: AbortController | undefined;
function clear() {
  accounts.value = [];
  rows.value = [];
  cursor.value = null;
}
async function load(more = false) {
  if (more && (busy.value || !cursor.value)) return;
  request?.abort();
  const signal = (request = new AbortController()).signal;
  if (!more) clear();
  error.value = "";
  busy.value = false;
  if (scope.value === null) {
    error.value = "运营商编号无效";
    return;
  }
  if (!signedIn.value) return;
  busy.value = true;
  try {
    const { data } = await api.get<ResponseBody<GrowthPage>>("/owners/growth", {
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
watch(scope, () => load(), { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>
<template>
  <main class="growth">
    <router-link to="/account">返回车主账户</router-link>
    <h1>我的成长值</h1>
    <p>
      成长值按运营商分别累计，不是会员积分。只计算运营商启用规则后的充电实付，退款按原单规则扣回。
    </p>
    <router-link :to="{ path: '/membership-levels', query: filters }"
      >查看会员等级说明</router-link
    >
    <p>
      <router-link :to="{ path: '/membership-progress', query: filters }"
        >查看我的会员等级</router-link
      >
    </p>
    <p v-if="error" role="alert">{{ error }}</p>
    <router-link v-if="scope === null" to="/growth">查看全部运营商</router-link>
    <GuestLoginLink
      v-else-if="!signedIn"
      icon="chart-trending-o"
      :to="{ path: '/account', query: { growth: '1', ...filters } }"
      >登录查看我的成长值</GuestLoginLink
    >
    <template v-else>
      <div class="operator-filter">
        <MobilePicker
          label="运营商"
          :value="scope"
          :options="options"
          @change="
            (value) =>
              router.replace({
                path: '/growth',
                query: { tenantId: value || undefined },
              })
          "
        /><van-button size="small" :disabled="busy" @click="load()"
          >刷新成长值</van-button
        >
      </div>
      <section v-if="visible.length" aria-label="运营商成长值余额">
        <h2>成长值余额</h2>
        <p v-for="account in visible" :key="account.tenantId">
          {{ account.operatorName }}：<strong
            >{{ account.balance }} 成长值</strong
          >
        </p>
      </section>
      <h2>成长值明细</h2>
      <p v-if="busy" role="status">正在读取成长值…</p>
      <p v-else-if="!error && !rows.length">当前范围暂无成长值流水。</p>
      <article v-for="entry in rows" :key="entry.id">
        <header>
          <h3>{{ entry.kind === "EARN" ? "充电实付" : "退款扣回" }}</h3>
          <strong
            >{{ entry.kind === "EARN" ? "+" : ""
            }}{{ entry.delta }} 成长值</strong
          >
        </header>
        <p>{{ entry.operatorName }} · {{ entry.stationName }}</p>
        <p>
          原单规则：版本 {{ entry.ruleVersion }} · 每满 1 元得
          {{ entry.growthPerYuan }} 成长值
        </p>
        <p>
          {{ entry.kind === "EARN" ? "实付" : "退款" }} ¥{{ entry.amount }} ·
          {{ time.format(entry.recordedAt) }}
        </p>
        <p>
          {{ entry.kind === "EARN" ? "支付单号" : "退款单号" }}：{{
            entry.sourceNo
          }}
        </p>
        <router-link
          :to="{
            path: `/orders/${entry.orderNo}`,
            query: { from: 'growth', ...filters },
          }"
          >查看来源订单：{{ entry.orderNo }}</router-link
        >
      </article>
      <van-button v-if="cursor" block :disabled="busy" @click="load(true)"
        >更多成长值明细</van-button
      >
    </template>
  </main>
</template>
<style scoped>
.growth {
  max-width: 560px;
  margin: auto;
  padding: 24px 18px;
  overflow-wrap: anywhere;
}
section,
article {
  background: white;
  border: 1px solid var(--line);
  border-radius: 14px;
  padding: 14px;
  margin: 12px 0;
}
header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
h3 {
  margin: 0;
}
strong,
a {
  color: var(--brand);
}
</style>
