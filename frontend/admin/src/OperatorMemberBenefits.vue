<script setup lang="ts">
import axios from "axios";
import { ElButton } from "element-plus";
import { onBeforeUnmount, ref, shallowRef } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { couponLabel, couponThreshold, type CouponBenefit, type CouponPage } from "../../shared/couponCampaigns";
import { orderTime } from "./adminChargingOrders";

interface Coupon extends CouponBenefit {
  id: string;
  couponNo: string;
  stationName: string;
  name: string;
  state: string;
  sourceKind: string;
  minimumAmount: number;
  expiresAt: number;
  usedOrder: string | null;
}

interface Point {
  id: string;
  kind: string;
  delta: string;
  recordedAt: number;
  stationName: string | null;
  orderNo: string | null;
  planName: string | null;
}

interface PointPage extends CouponPage<Point> {
  accounts: { balance: string }[];
}

const props = defineProps<{ endpoint: string }>();
const emit = defineEmits<{ denied: [message: string] }>();
const couponStates: Record<string, string> = { AVAILABLE: "可用", USED: "已使用", EXPIRED: "已过期" };
const couponSources: Record<string, string> = { MANUAL: "人工发券", CAMPAIGN: "活动领取", MEMBERSHIP: "会员赠券" };
const pointKinds: Record<string, string> = { EARN: "充电实付", REFUND: "退款冲回", MEMBERSHIP_GIFT: "会员赠分" };

function usePage<Row, Page extends CouponPage<Row>>(resource: "coupons" | "points") {
  const page = shallowRef<Page>(), loading = ref(false), error = ref("");
  let request: AbortController | undefined;
  onBeforeUnmount(() => request?.abort());

  async function load() {
    const previous = page.value;
    if (loading.value || (previous && !previous.nextBeforeId)) return;
    const { signal } = (request = new AbortController());
    loading.value = true;
    error.value = "";
    try {
      const { data } = await api.get<ResponseBody<Page>>(`${props.endpoint}/${resource}`, {
        params: { beforeId: previous?.nextBeforeId }, signal,
      });
      if (!signal.aborted) {
        const next = data.data;
        page.value = previous ? { ...next, items: [...previous.items, ...next.items] } : next;
      }
    } catch (cause) {
      if (signal.aborted) return;
      error.value = errorText(cause);
      if (axios.isAxiosError(cause) && [401, 403, 404].includes(cause.response?.status ?? 0)) emit("denied", error.value);
    } finally {
      if (!signal.aborted) loading.value = false;
    }
  }

  return { page, loading, error, load };
}

const { page: coupons, loading: loadingCoupons, error: couponError, load: loadCoupons } = usePage<Coupon, CouponPage<Coupon>>("coupons");
const { page: points, loading: loadingPoints, error: pointError, load: loadPoints } = usePage<Point, PointPage>("points");
</script>

<template>
  <section class="panel" aria-label="本运营商优惠券">
    <h2>本运营商优惠券</h2>
    <p v-if="couponError" role="alert" class="error">{{ couponError }}</p>
    <p v-if="loadingCoupons" role="status">正在读取优惠券…</p>
    <p v-if="coupons && !coupons.items.length">暂无本运营商优惠券。</p>
    <div v-if="coupons?.items.length" class="table-scroll"><table>
      <thead><tr><th scope="col">券名 / 券号</th><th scope="col">适用站点</th><th scope="col">优惠</th><th scope="col">来源</th>
        <th scope="col">状态</th><th scope="col">到期时间（北京时间）</th><th scope="col">核销订单</th></tr></thead>
      <tbody><tr v-for="coupon in coupons.items" :key="coupon.id">
        <td>{{ coupon.name }} / {{ coupon.couponNo }}</td><td>{{ coupon.stationName }}</td>
        <td>{{ couponLabel(coupon) }} · {{ couponThreshold(Number(coupon.minimumAmount).toFixed(2)) }}</td>
        <td>{{ couponSources[coupon.sourceKind] ?? coupon.sourceKind }}</td><td>{{ couponStates[coupon.state] ?? coupon.state }}</td>
        <td>{{ orderTime(coupon.expiresAt) }}</td><td>{{ coupon.usedOrder ?? "—" }}</td>
      </tr></tbody>
    </table></div>
    <el-button v-if="!coupons || coupons.nextBeforeId" :disabled="loadingCoupons" @click="loadCoupons">
      {{ coupons ? "加载更多优惠券" : "查看优惠券" }}
    </el-button>
  </section>
  <section class="panel" aria-label="本运营商积分">
    <h2>本运营商积分</h2>
    <p v-if="points">积分余额：{{ points.accounts[0]?.balance ?? "0" }}</p>
    <p v-if="pointError" role="alert" class="error">{{ pointError }}</p>
    <p v-if="loadingPoints" role="status">正在读取积分…</p>
    <p v-if="points && !points.items.length">暂无本运营商积分明细。</p>
    <div v-if="points?.items.length" class="table-scroll"><table>
      <thead><tr><th scope="col">入账时间（北京时间）</th><th scope="col">来源</th><th scope="col">积分变化</th>
        <th scope="col">站点 / 套餐</th><th scope="col">关联充电订单</th></tr></thead>
      <tbody><tr v-for="item in points.items" :key="item.id">
        <td>{{ orderTime(item.recordedAt) }}</td><td>{{ pointKinds[item.kind] ?? item.kind }}</td><td>{{ item.delta }}</td>
        <td>{{ item.stationName ?? item.planName ?? "—" }}</td><td>{{ item.orderNo ?? "—" }}</td>
      </tr></tbody>
    </table></div>
    <el-button v-if="!points || points.nextBeforeId" :disabled="loadingPoints" @click="loadPoints">
      {{ points ? "加载更多积分明细" : "查看积分" }}
    </el-button>
  </section>
</template>

<style scoped>
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; }
th, td { padding: 0.5rem; text-align: left; border-bottom: 1px solid var(--el-border-color-light); white-space: nowrap; }
</style>
