<script setup lang="ts">
import { Button as VanButton } from "vant";
import GuestLoginLink from "./GuestLoginLink.vue";
import { onMounted, onBeforeUnmount, ref } from "vue";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { ownerHeaders, ownerTokenKey } from "./orders";
interface Coupon {
  couponNo: string;
  name: string;
  stationName: string;
  amount: number;
  minimumAmount: number;
  issuedAt: number;
  expiresAt: number;
  state: "AVAILABLE" | "EXPIRED" | "USED";
  usedOrder: string | null;
}
const labels = { AVAILABLE: "可使用", EXPIRED: "已过期", USED: "已使用" };
const rows = ref<Coupon[]>([]),
  cursor = ref<string | null>(null),
  signedIn = ref(!!sessionStorage.getItem(ownerTokenKey)),
  busy = ref(false),
  error = ref(""),
  stop = new AbortController();
const time = (ms: number) =>
  new Date(ms).toLocaleString("zh-CN", { hour12: false });
async function load(more = false) {
  if (busy.value || !signedIn.value) return;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<
      ResponseBody<{ items: Coupon[]; nextBeforeId: string | null }>
    >("/owners/coupons", {
      headers: ownerHeaders(),
      params: { beforeId: more ? cursor.value : undefined },
      signal: stop.signal,
    });
    rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextBeforeId;
  } catch (e) {
    if (stop.signal.aborted) return;
    if (axios.isAxiosError(e) && e.response?.status === 401) {
      sessionStorage.removeItem(ownerTokenKey);
      signedIn.value = false;
      rows.value = [];
    } else error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
onMounted(() => load());
onBeforeUnmount(() => stop.abort());
</script>
<template>
  <main class="wallet">
    <router-link to="/account">返回车主账户</router-link>
    <h1>我的充电优惠券</h1>
    <GuestLoginLink
      v-if="!signedIn"
      icon="coupon-o"
      :to="{ path: '/account', query: { coupons: '1' } }"
    >
      登录车主账户查看优惠券
    </GuestLoginLink>
    <template v-else>
      <van-button @click="load()" :disabled="busy">刷新优惠券</van-button>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-else-if="!rows.length">
        {{ busy ? "正在读取优惠券…" : "暂无充电优惠券。" }}
      </p>
      <article v-for="c in rows" :key="c.couponNo">
        <header>
          <h2>{{ c.name }}</h2>
          <strong>{{ labels[c.state] }}</strong>
        </header>
        <p class="amount">¥{{ c.amount.toFixed(2) }}</p>
        <p>
          {{ c.stationName }} ·
          {{
            c.minimumAmount > 0
              ? "满 " + c.minimumAmount.toFixed(2) + " 元可用"
              : "无最低消费"
          }}
        </p>
        <p>{{ time(c.issuedAt) }} 至 {{ time(c.expiresAt) }}</p>
        <router-link v-if="c.usedOrder" :to="`/orders/${c.usedOrder}`">
          查看抵扣订单
        </router-link>
      </article>
      <van-button v-if="cursor" :disabled="busy" @click="load(true)">
        加载更多
      </van-button>
    </template>
  </main>
</template>
<style scoped>
.wallet {
  max-width: 560px;
  margin: auto;
  padding: 28px 20px;
}
.wallet article {
  padding: 18px;
  margin: 12px 0;
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
}
header {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
}
header h2 {
  font-size: 1.05rem;
  margin: 0;
}
.amount {
  font-size: 1.45rem;
  color: var(--brand);
  font-weight: 700;
}
.wallet a {
  color: var(--brand);
}
</style>
