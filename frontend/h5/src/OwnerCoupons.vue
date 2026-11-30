<script setup lang="ts">
import { Button as VanButton, Tab as VanTab, Tabs as VanTabs } from "vant";
import GuestLoginLink from "./GuestLoginLink.vue";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { ownerHeaders, ownerTokenKey } from "./orders";
import { membershipNumber } from "../../shared/membership";
import {
  couponLabel,
  couponThreshold,
  type CouponBenefit,
  type CouponCampaign,
  type CouponPage,
} from "../../shared/couponCampaigns";
interface Coupon extends CouponBenefit {
  couponNo: string;
  name: string;
  stationName: string;
  amount: number | null;
  minimumAmount: number;
  issuedAt: number;
  expiresAt: number;
  state: "AVAILABLE" | "EXPIRED" | "USED";
  usedOrder: string | null;
  sourceKind: "MANUAL" | "CAMPAIGN" | "MEMBERSHIP";
  membershipPurchaseNo: string | null;
}
const labels = { AVAILABLE: "可使用", EXPIRED: "已过期", USED: "已使用" };
const route = useRoute(),
  router = useRouter();
const tab = computed(() => (route.query.tab === "claim" ? "claim" : "mine"));
const purchaseFilter = computed(() =>
  tab.value === "mine" ? membershipNumber(route.query.purchaseNo) : undefined,
);
const rows = ref<Coupon[]>([]),
  offers = ref<CouponCampaign[]>([]),
  cursor = ref<string | null>(null),
  signedIn = ref(!!sessionStorage.getItem(ownerTokenKey)),
  busy = ref(false),
  claiming = ref(""),
  notice = ref(""),
  error = ref(""),
  stop = new AbortController();
let read: AbortController | undefined;
const time = (ms: number) =>
  new Date(ms).toLocaleString("zh-CN", { hour12: false });
function report(cause: unknown) {
  if (axios.isAxiosError(cause) && cause.response?.status === 401) {
    sessionStorage.removeItem(ownerTokenKey);
    signedIn.value = false;
    rows.value = [];
    offers.value = [];
  } else error.value = errorText(cause);
}
async function load(more = false) {
  if (!signedIn.value) return;
  read?.abort();
  const { signal } = (read = new AbortController());
  busy.value = true;
  error.value = "";
  try {
    const config = {
      headers: ownerHeaders(),
      params: {
        beforeId: more ? cursor.value : undefined,
        ...(purchaseFilter.value
          ? { membershipPurchaseNo: purchaseFilter.value }
          : {}),
      },
      signal,
    };
    if (tab.value === "claim") {
      const { data } = await api.get<ResponseBody<CouponPage<CouponCampaign>>>(
        "/owners/coupon-campaigns",
        config,
      );
      if (signal.aborted) return;
      offers.value = more
        ? offers.value.concat(data.data.items)
        : data.data.items;
      cursor.value = data.data.nextBeforeId;
    } else {
      const { data } = await api.get<ResponseBody<CouponPage<Coupon>>>(
        "/owners/coupons",
        config,
      );
      if (signal.aborted) return;
      rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
      cursor.value = data.data.nextBeforeId;
    }
  } catch (cause) {
    if (!signal.aborted) report(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
async function claim(campaign: CouponCampaign) {
  if (claiming.value || busy.value) return;
  claiming.value = campaign.id;
  notice.value = error.value = "";
  try {
    const { data } = await api.post<ResponseBody<Coupon>>(
      `/owners/coupon-campaigns/${campaign.id}/claim`,
      null,
      { headers: ownerHeaders(), signal: stop.signal },
    );
    notice.value = `「${data.data.name}」已在我的券中。`;
    await load();
  } catch (cause) {
    if (stop.signal.aborted) return;
    if (
      axios.isAxiosError(cause) &&
      [404, 409].includes(cause.response?.status || 0)
    )
      await load();
    report(cause);
  } finally {
    claiming.value = "";
  }
}
function selectTab(name: string | number) {
  void router.replace({
    path: "/coupons",
    query: name === "claim" ? { tab: "claim" } : {},
  });
}
watch(
  [tab, purchaseFilter],
  () => {
    rows.value = [];
    offers.value = [];
    cursor.value = null;
    notice.value = "";
    void load();
  },
  { immediate: true },
);
onBeforeUnmount(() => {
  read?.abort();
  stop.abort();
});
</script>
<template>
  <main class="wallet">
    <router-link to="/account">返回车主账户</router-link>
    <h1>我的充电优惠券</h1>
    <GuestLoginLink
      v-if="!signedIn"
      icon="coupon-o"
      :to="{
        path: '/account',
        query: {
          coupons: tab === 'claim' ? 'claim' : '1',
          purchaseNo: purchaseFilter,
        },
      }"
    >
      登录车主账户查看或领取优惠券
    </GuestLoginLink>
    <template v-else>
      <van-tabs
        type="card"
        :active="tab"
        aria-label="优惠券分类"
        @change="selectTab"
      >
        <van-tab name="mine" title="我的券" :disabled="!!claiming" />
        <van-tab name="claim" title="领券中心" :disabled="!!claiming" />
      </van-tabs>
      <p v-if="purchaseFilter">
        仅看本笔会员购买赠券。<router-link to="/coupons"
          >查看全部优惠券</router-link
        >
      </p>
      <van-button @click="load()" :disabled="busy || !!claiming"
        >刷新优惠券</van-button
      >
      <p v-if="notice" role="status">{{ notice }}</p>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-else-if="!(tab === 'claim' ? offers : rows).length">
        {{
          busy
            ? "正在读取优惠券…"
            : tab === "claim"
              ? "暂无可领取的站点券。"
              : "暂无充电优惠券。"
        }}
      </p>
      <article v-for="campaign in offers" :key="campaign.id">
        <header>
          <h2>{{ campaign.name }}</h2>
          <strong class="amount">{{ couponLabel(campaign) }}</strong>
        </header>
        <p>{{ campaign.operatorName }} · 仅限{{ campaign.stationName }}</p>
        <p>
          {{ couponThreshold(campaign.minimumAmount) }} · 领取后
          {{ campaign.validDays }} 天有效
        </p>
        <p>
          每人限一张 · 剩余 {{ campaign.remaining }} 张<br />{{
            time(campaign.claimUntil)
          }}
          截止领取
        </p>
        <van-button
          type="primary"
          block
          :loading="claiming === campaign.id"
          :disabled="busy || !!claiming"
          @click="claim(campaign)"
          >立即领取</van-button
        >
      </article>
      <article v-for="c in rows" :key="c.couponNo">
        <header>
          <h2>{{ c.name }}</h2>
          <strong>{{ labels[c.state] }}</strong>
        </header>
        <p class="amount">{{ couponLabel(c) }}</p>
        <p>
          {{ c.stationName }} ·
          {{
            c.minimumAmount > 0
              ? "满 " + c.minimumAmount.toFixed(2) + " 元可用"
              : "无最低消费"
          }}
        </p>
        <p>{{ time(c.issuedAt) }} 至 {{ time(c.expiresAt) }}</p>
        <p v-if="c.sourceKind === 'MEMBERSHIP'">
          会员购买赠券 ·
          <router-link
            :to="{
              path: `/memberships/${c.membershipPurchaseNo}`,
              query: {
                from: 'coupons',
                filtered: purchaseFilter ? '1' : undefined,
              },
            }"
            >查看来源会员购买单</router-link
          >
        </p>
        <p v-else-if="c.sourceKind === 'CAMPAIGN' || c.sourceKind === 'MANUAL'">
          {{ c.sourceKind === "CAMPAIGN" ? "领券活动" : "站点人工发放" }}
        </p>
        <router-link v-if="c.usedOrder" :to="`/orders/${c.usedOrder}`">
          查看抵扣订单
        </router-link>
      </article>
      <van-button
        v-if="cursor"
        :disabled="busy || !!claiming"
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
  padding: 28px 20px;
}
.wallet article {
  padding: 18px;
  margin: 12px 0;
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
}
.wallet .van-tabs {
  margin-bottom: 16px;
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
