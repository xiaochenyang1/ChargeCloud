<script setup lang="ts">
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
import type { MemberPlan } from "../../shared/membership";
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
function filter(e: Event) {
  void router.replace({
    path: "/membership-plans",
    query: { tenantId: (e.target as HTMLSelectElement).value || undefined },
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
</script>
<template>
  <main class="catalog">
    <router-link to="/">返回站点目录</router-link>
    <header>
      <h1>会员套餐</h1>
      <button :disabled="busy" @click="load()">刷新</button>
    </header>
    <router-link to="/memberships">我的会员与购买记录</router-link>
    <label
      >运营商<select :disabled="ordering" :value="tenant" @change="filter">
        <option value="">全部运营商</option>
        <option
          v-if="tenant && !operators.some((o) => o.id === tenant)"
          :value="tenant"
        >
          所选运营商
        </option>
        <option v-for="o in operators" :key="o.id" :value="o.id">
          {{ o.name }}
        </option>
      </select></label
    >
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取套餐…</p>
    <p v-else-if="!error && !rows.length" class="empty">
      当前暂无已上架的会员套餐。
    </p>
    <article v-for="p in rows" :key="p.id">
      <p class="operator">{{ p.operatorName }}</p>
      <h2>{{ p.name }}</h2>
      <p class="price">
        <strong>¥{{ p.price }}</strong> / {{ p.durationDays }} 天
      </p>
      <h3>套餐权益</h3>
      <p class="benefits">{{ p.benefits }}</p>
      <button :disabled="ordering || busy" @click="buy(p)">购买或续费</button>
    </article>
    <button v-if="cursor" :disabled="busy" @click="load(true)">加载更多</button>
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
header,
label {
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
button,
select {
  border: 1px solid var(--line);
  border-radius: 8px;
  background: white;
  color: inherit;
  padding: 8px 12px;
}
label {
  justify-content: flex-start;
  margin: 16px 0;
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
  color: #406258;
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
