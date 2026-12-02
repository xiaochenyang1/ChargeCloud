<script setup lang="ts">
import { ElButton } from "element-plus";
import { orderTime } from "./adminChargingOrders";
import { useMemberPage } from "./useMemberPage";

interface ActivityEntry {
  id: string;
  kind: string;
  occurredAt: number;
  referenceNo: string;
  subject: string;
  amount: string | null;
}

interface ActivityPage { items: ActivityEntry[]; nextCursor: string | null }

const props = defineProps<{ endpoint: string }>();
const emit = defineEmits<{ denied: [message: string] }>();
const { page, loading, error, load } = useMemberPage<ActivityPage>(
  () => `${props.endpoint}/activity`, "cursor", result => result.nextCursor, message => emit("denied", message),
);
const kinds: Record<string, string> = {
  ORDER_CREATED: "充电下单", CHARGING_STARTED: "开始充电", CHARGING_ENDED: "结束充电",
  PAYMENT: "充电付款入账", REFUND: "退款入账", MEMBERSHIP_PAID: "会员购买入账", COUPON_ISSUED: "获得优惠券",
};
</script>

<template>
  <section class="panel" aria-label="本运营商业务动态">
    <h2>本运营商业务动态</h2>
    <p>按业务时间从新到旧展示，不含浏览和定位记录。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="loading" role="status">正在读取业务动态…</p>
    <p v-if="page && !page.items.length">暂无本运营商业务动态。</p>
    <ol v-if="page?.items.length" class="events">
      <li v-for="item in page.items" :key="item.id">
        <strong>{{ kinds[item.kind] ?? item.kind }}</strong> · {{ item.subject }}
        <span v-if="item.amount !== null"> · ¥{{ item.amount }}</span>
        <div class="detail"><time :datetime="new Date(item.occurredAt).toISOString()">{{ orderTime(item.occurredAt) }}（北京时间）</time> · {{ item.referenceNo }}</div>
      </li>
    </ol>
    <el-button v-if="!page || page.nextCursor" :disabled="loading" @click="load">
      {{ page ? "加载更多动态" : "查看业务动态" }}
    </el-button>
  </section>
</template>

<style scoped>
.events { list-style: none; padding: 0 0 0 1rem; border-left: 2px solid var(--el-border-color-light); }
.events li + li { margin-top: 1rem; }
.detail { color: var(--el-text-color-secondary); font-size: 0.875rem; overflow-wrap: anywhere; }
</style>
