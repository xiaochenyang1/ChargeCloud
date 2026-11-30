<script setup lang="ts">
import { Button as VanButton } from "vant";
import { onBeforeUnmount, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import {
  giftCouponLabel,
  type MemberPurchase as Purchase,
} from "../../shared/membership";
import { ownerHeaders, ownerTokenKey } from "./orders";
const props = defineProps<{ purchaseNo?: string }>();
const route = useRoute(),
  router = useRouter();
const labels = {
  CREATED: "待付款",
  PENDING: "等待支付宝确认",
  PAID: "已付款",
  CLOSED: "交易已关闭",
};

interface Current {
  tenantId: string;
  operatorName: string;
  planName: string;
  benefits: string;
  benefitEndsAt: number;
  memberUntil: number;
}
interface History {
  items: Purchase[];
  memberships: Current[];
  nextBeforeId: string | null;
}
const rows = ref<Purchase[]>([]),
  memberships = ref<Current[]>([]),
  selected = ref<Purchase | null>(null),
  cursor = ref<string | null>(null),
  loading = ref(false),
  error = ref("");
const endpoint = "/owners/membership-purchases";
const format = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hour12: false,
});
function time(ms: number) {
  return Number.isFinite(new Date(ms).getTime())
    ? format.format(ms)
    : "超出可显示的日期范围";
}
let request: AbortController | undefined;
function login() {
  return router.replace({
    path: "/account",
    query: {
      membership: "1",
      purchaseNo: props.purchaseNo,
      paymentReturn: route.query.paymentReturn === "1" ? "1" : undefined,
      ...(route.query.from === "points"
        ? { from: "points", tenantId: route.query.tenantId }
        : route.query.from === "coupons"
          ? {
              from: "coupons",
              filtered: route.query.filtered === "1" ? "1" : undefined,
            }
          : {}),
    },
  });
}
async function load(action: "read" | "more" | "pay" | "query" = "read") {
  request?.abort();
  if (!sessionStorage.getItem(ownerTokenKey)) {
    void login();
    return;
  }
  const signal = (request = new AbortController()).signal;
  const options = { signal, headers: ownerHeaders() };
  loading.value = true;
  error.value = "";
  try {
    if (props.purchaseNo) {
      const url = `${endpoint}/${encodeURIComponent(props.purchaseNo)}`;
      if (action === "pay") {
        const { data } = await api.post<
          ResponseBody<{ purchase: Purchase; checkoutUrl: string | null }>
        >(url + "/payment", null, options);
        if (signal.aborted) return;
        selected.value = data.data.purchase;
        if (data.data.checkoutUrl)
          window.location.assign(data.data.checkoutUrl);
      } else {
        const { data } =
          action === "query"
            ? await api.post<ResponseBody<Purchase>>(
                url + "/payment/query",
                null,
                options,
              )
            : await api.get<ResponseBody<Purchase>>(url, options);
        if (!signal.aborted) selected.value = data.data;
      }
    } else {
      const { data } = await api.get<ResponseBody<History>>(endpoint, {
        ...options,
        params: { beforeId: action === "more" ? cursor.value : undefined },
      });
      if (signal.aborted) return;
      memberships.value = data.data.memberships;
      rows.value =
        action === "more"
          ? rows.value.concat(data.data.items)
          : data.data.items;
      cursor.value = data.data.nextBeforeId;
    }
  } catch (e) {
    if (signal.aborted) return;
    if (axios.isAxiosError(e) && e.response?.status === 401) {
      sessionStorage.removeItem(ownerTokenKey);
      await login();
    } else {
      error.value = errorText(e);
      if (axios.isAxiosError(e) && e.response?.status === 404)
        selected.value = null;
    }
  } finally {
    if (!signal.aborted) loading.value = false;
  }
}
watch(
  () => props.purchaseNo,
  async () => {
    selected.value = null;
    rows.value = [];
    memberships.value = [];
    cursor.value = null;
    const number = props.purchaseNo;
    const returned = number && route.query.paymentReturn === "1";
    await load();
    if (returned && selected.value && route.path === `/memberships/${number}`) {
      await load("query");
      if (
        route.path === `/memberships/${number}` &&
        sessionStorage.getItem(ownerTokenKey)
      ) {
        await router.replace({
          path: route.path,
          query: { ...route.query, paymentReturn: undefined },
        });
      }
    }
  },
  { immediate: true },
);
onBeforeUnmount(() => request?.abort());
</script>
<template>
  <main class="membership">
    <router-link
      v-if="route.query.from === 'wallet'"
      :to="{
        path: '/wallet',
        query: { tenantId: route.query.tenantId, kind: route.query.kind },
      }"
    >
      返回我的钱包
    </router-link>
    <router-link
      v-else-if="route.query.from === 'points'"
      :to="{ path: '/points', query: { tenantId: route.query.tenantId } }"
      >返回我的积分</router-link
    >
    <router-link
      v-else-if="route.query.from === 'coupons'"
      :to="{
        path: '/coupons',
        query: {
          purchaseNo: route.query.filtered === '1' ? purchaseNo : undefined,
        },
      }"
      >返回我的券</router-link
    >
    <router-link v-else :to="purchaseNo ? '/memberships' : '/account'">
      {{ purchaseNo ? "返回我的会员" : "返回车主账户" }}
    </router-link>
    <header>
      <h1>{{ purchaseNo ? "会员购买单" : "我的会员" }}</h1>
      <van-button :disabled="loading" @click="load()">刷新</van-button>
    </header>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="loading" role="status">正在读取…</p>
    <template v-if="purchaseNo && selected">
      <article>
        <p>{{ selected.operatorName }}</p>
        <h2>{{ selected.planName }}</h2>
        <strong>¥{{ selected.price }} / {{ selected.durationDays }} 天</strong>
        <p>{{ labels[selected.state] }}</p>
        <h3>购买时的权益</h3>
        <p class="terms">{{ selected.benefits }}</p>
        <template v-if="selected.giftCoupon">
          <p>购买时约定的赠券：{{ giftCouponLabel(selected.giftCoupon) }}</p>
          <router-link
            v-if="selected.state === 'PAID'"
            :to="{
              path: '/coupons',
              query: { purchaseNo: selected.purchaseNo },
            }"
            >查看本单已赠的券</router-link
          >
          <p v-else>
            {{
              selected.state === "CLOSED"
                ? "交易已关闭，未发券。"
                : "付款确认后发券，当前尚未发放。"
            }}
          </p>
        </template>
        <p v-if="!selected.giftPoints">本单不赠送积分。</p>
        <p v-else-if="selected.state === 'PAID'">
          本单已赠送 {{ selected.giftPoints }} 分。
        </p>
        <p v-else-if="selected.state === 'CLOSED'">
          交易已关闭，未发放本单约定的 {{ selected.giftPoints }} 分。
        </p>
        <p v-else>付款确认后赠送 {{ selected.giftPoints }} 分。</p>
        <p>购买单号 {{ selected.purchaseNo }}</p>
        <p>
          套餐版本 {{ selected.planRevision }} · 下单于
          {{ time(selected.createdAt) }}
        </p>
        <p v-if="selected.tradeNo">支付宝交易号 {{ selected.tradeNo }}</p>
        <p v-if="selected.startsAt != null && selected.endsAt != null">
          权益有效期 {{ time(selected.startsAt) }} 至
          {{ time(selected.endsAt) }}（北京时间）
        </p>
        <template
          v-if="selected.state === 'CREATED' || selected.state === 'PENDING'"
        >
          <van-button type="primary" :disabled="loading" @click="load('pay')">
            支付宝沙箱付款 ¥ {{ selected.price }}
          </van-button>
          <van-button
            v-if="selected.state === 'PENDING'"
            :disabled="loading"
            @click="load('query')"
          >
            核对付款结果
          </van-button>
        </template>
        <router-link v-if="selected.state === 'CLOSED'" to="/membership-plans">
          重新选择套餐
        </router-link>
      </article>
    </template>
    <template v-else-if="!purchaseNo">
      <router-link to="/membership-plans">选购或续费会员套餐</router-link>
      <router-link to="/points">查看我的会员积分</router-link>
      <h2>当前会员权益</h2>
      <p v-if="!loading && !error && !memberships.length">
        暂无生效的会员权益。
      </p>
      <article v-for="m in memberships" :key="m.tenantId">
        <p>{{ m.operatorName }}</p>
        <h3>{{ m.planName }}</h3>
        <router-link
          :to="{ path: '/membership-levels', query: { tenantId: m.tenantId } }"
          >本运营商等级说明</router-link
        >
        <p class="terms">{{ m.benefits }}</p>
        <p>本段权益至 {{ time(m.benefitEndsAt) }}</p>
        <p>会员到期 {{ time(m.memberUntil) }}</p>
      </article>
      <h2>购买记录</h2>
      <p v-if="!loading && !error && !rows.length">暂无购买记录。</p>
      <article v-for="p in rows" :key="p.purchaseNo">
        <router-link :to="`/memberships/${p.purchaseNo}`">
          {{ p.planName }} · {{ labels[p.state] }}
        </router-link>
        <p>{{ p.operatorName }} · ¥{{ p.price }} / {{ p.durationDays }} 天</p>
        <p>{{ time(p.createdAt) }}</p>
      </article>
      <van-button v-if="cursor" :disabled="loading" @click="load('more')">
        加载更多
      </van-button>
    </template>
  </main>
</template>
<style scoped>
.membership {
  max-width: 560px;
  margin: auto;
  padding: 26px 18px 50px;
  color: var(--ink);
}
.membership a {
  color: var(--brand);
}
header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
article {
  margin: 12px 0 20px;
  padding: 16px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 10px;
  overflow-wrap: anywhere;
}
article p {
  margin: 8px 0;
}
h2 {
  font-size: 1.2rem;
}
h3 {
  font-size: 1rem;
}
.terms {
  white-space: pre-wrap;
}
.van-button {
  margin: 4px 6px 4px 0;
}
[role="alert"] {
  color: #9b3825;
}
</style>
