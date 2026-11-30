<script setup lang="ts">
import { Button as VanButton } from "vant";
import MobilePicker from "./MobilePicker.vue";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import {
  api,
  errorText,
  type Operator,
  type Page,
  type ResponseBody,
} from "../../shared/api";
import axios from "axios";
import { ownerHeaders, ownerTokenKey, requestId } from "./orders";
import { giftCouponLabel, type MemberPlan } from "../../shared/membership";
const route = useRoute(),
  router = useRouter();
const tenant = computed(() =>
  typeof route.query.tenantId === "string" &&
  /^[1-9]\d*$/.test(route.query.tenantId)
    ? route.query.tenantId
    : "",
);
const operators = ref<Operator[]>([]),
  rows = ref<MemberPlan[]>([]),
  cursor = ref<string | null>(null),
  busy = ref(false),
  error = ref("");
let request: AbortController | undefined;
const ordering = ref(false);
let purchaseRequest: AbortController | undefined;
async function buy(plan: MemberPlan) {
  if (ordering.value) return;
  const login = () =>
    router.push({
      path: "/account",
      query: { membership: "catalog", tenantId: tenant.value || undefined },
    });
  if (!sessionStorage.getItem(ownerTokenKey)) {
    await login();
    return;
  }
  const key = `member-purchase-${plan.id}-${plan.revision}`;
  const id = sessionStorage.getItem(key) || requestId();
  sessionStorage.setItem(key, id);
  ordering.value = true;
  error.value = "";
  const signal = (purchaseRequest = new AbortController()).signal;
  try {
    const { data } = await api.post<ResponseBody<{ purchaseNo: string }>>(
      "/owners/membership-purchases",
      { planId: plan.id, expectedRevision: plan.revision, requestId: id },
      { headers: ownerHeaders(), signal },
    );
    if (signal.aborted) return;
    await router.push(`/memberships/${data.data.purchaseNo}`);
    sessionStorage.removeItem(key);
  } catch (e) {
    if (signal.aborted) return;
    if (axios.isAxiosError(e) && e.response?.status === 401) {
      sessionStorage.removeItem(ownerTokenKey);
      await login();
    } else error.value = errorText(e);
  } finally {
    if (!signal.aborted) ordering.value = false;
  }
}
function filter(value: string) {
  void router.replace({
    path: "/membership-plans",
    query: { tenantId: value || undefined },
  });
}
async function load(more = false) {
  request?.abort();
  const signal = (request = new AbortController()).signal;
  if (!more) {
    rows.value = [];
    cursor.value = null;
  }
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<
      ResponseBody<Page<MemberPlan> & { operators: Operator[] }>
    >("/membership-plans", {
      signal,
      params: {
        tenantId: tenant.value || undefined,
        afterId: more ? cursor.value : undefined,
      },
    });
    if (signal.aborted) return;
    operators.value = data.data.operators;
    rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (e) {
    if (!signal.aborted) error.value = errorText(e);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
watch(tenant, () => load(), { immediate: true });
onBeforeUnmount(() => {
  request?.abort();
  purchaseRequest?.abort();
});
const operatorOptions = computed(() => {
  const choices = operators.value.map((operator) => ({
    value: operator.id,
    text: operator.name,
  }));
  if (tenant.value && !choices.some((choice) => choice.value === tenant.value))
    choices.unshift({ value: tenant.value, text: "所选运营商" });
  return [{ value: "", text: "全部运营商" }, ...choices];
});
</script>
<template>
  <main class="catalog">
    <router-link to="/">返回站点目录</router-link>
    <header>
      <h1>会员套餐</h1>
      <van-button :disabled="busy" @click="load()">刷新</van-button>
    </header>
    <nav class="member-links" aria-label="会员服务">
      <router-link to="/memberships">我的会员与购买记录</router-link>
      <router-link
        :to="{
          path: '/membership-levels',
          query: { tenantId: tenant || undefined },
        }"
        >会员等级说明</router-link
      >
    </nav>
    <div class="operator-filter">
      <span>运营商</span>
      <MobilePicker
        label="运营商"
        :value="tenant"
        :options="operatorOptions"
        :disabled="ordering"
        @change="filter"
      />
    </div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取套餐…</p>
    <p v-else-if="!error && !rows.length" class="empty">
      当前暂无已上架的会员套餐。
    </p>
    <article v-for="p in rows" :key="p.id">
      <p class="operator">{{ p.operatorName }}</p>
      <h2>{{ p.name }}</h2>
      <p class="price">
        <strong>¥{{ p.price }}</strong>
        / {{ p.durationDays }} 天
      </p>
      <h3>套餐权益</h3>
      <p class="benefits">{{ p.benefits }}</p>
      <p v-if="p.giftCoupon">
        开通或续费，付款后赠一张：{{ giftCouponLabel(p.giftCoupon) }}
      </p>
      <p>
        {{
          p.giftPoints
            ? `开通或续费，付款确认后赠送 ${p.giftPoints} 分。`
            : "本套餐不赠送积分。"
        }}
      </p>
      <van-button type="primary" :disabled="ordering || busy" @click="buy(p)">
        购买或续费
      </van-button>
    </article>
    <van-button v-if="cursor" :disabled="busy" @click="load(true)">
      加载更多
    </van-button>
  </main>
</template>
<style scoped>
.catalog {
  max-width: 560px;
  margin: auto;
  padding: 26px 18px 50px;
}
.catalog a,
.operator,
.price strong {
  color: var(--brand);
}
.member-links {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
}
header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}
header {
  margin: 22px 0;
}
h1,
h2,
h3 {
  margin: 0;
}
article {
  margin: 14px 0;
  padding: 20px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
  overflow-wrap: anywhere;
}
.operator {
  font-size: 0.88rem;
  margin-bottom: 5px;
}
h2 {
  font-size: 1.3rem;
}
.price {
  margin: 12px 0;
  color: var(--muted);
}
.price strong {
  font-size: 1.55rem;
  font-variant-numeric: tabular-nums;
}
h3 {
  border-top: 1px solid var(--line);
  padding-top: 14px;
  font-size: 0.94rem;
}
.benefits {
  white-space: pre-wrap;
  margin: 8px 0 0;
  line-height: 1.55;
}
.empty {
  margin: 24px 0;
}
</style>
