<script setup lang="ts">
import axios from "axios";
import { ElButton } from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import type { MemberSpending } from "../../shared/wallet";
import { orderStates, paymentStates, orderTime, type AdminChargingOrderPage } from "./adminChargingOrders";
import MemberSpendingSummary from "./MemberSpendingSummary.vue";
import OperatorMemberActivity from "./OperatorMemberActivity.vue";
import OperatorMemberBenefits from "./OperatorMemberBenefits.vue";

interface Profile {
  tenantId: string;
  operatorName: string;
  member: { ownerId: string; maskedPhone: string; balance: string; levelRank: number | null };
  levelName: string | null;
  spending: MemberSpending;
  orders: AdminChargingOrderPage;
}

const props = defineProps<{ tenantId: string; ownerId: string }>();
const endpoint = computed(() => `/admin/operators/${encodeURIComponent(props.tenantId)}/members/${encodeURIComponent(props.ownerId)}`);
const profile = ref<Profile | null>(null), error = ref(""), busy = ref(false);
let request: AbortController | undefined;

function deny(message: string) {
  request?.abort();
  profile.value = null;
  busy.value = false;
  error.value = message;
}

async function load(more = false) {
  const previous = profile.value;
  const beforeId = more ? previous?.orders.nextBeforeId : undefined;
  if (more && (busy.value || !beforeId)) return;
  request?.abort();
  const { signal } = (request = new AbortController());
  if (!more) profile.value = null;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<Profile>>(endpoint.value, { params: { beforeId }, signal });
    if (signal.aborted) return;
    const current = data.data;
    profile.value = more && previous ? {
      ...current, orders: { ...current.orders, items: [...previous.orders.items, ...current.orders.items] },
    } : current;
  } catch (cause) {
    if (signal.aborted) return;
    if (axios.isAxiosError(cause) && [401, 403, 404].includes(cause.response?.status ?? 0)) profile.value = null;
    error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}

watch([() => props.tenantId, () => props.ownerId], () => void load(), { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>

<template>
  <main class="workspace">
    <div class="heading"><h1>车主详情</h1><router-link class="action" :to="`/operators/${props.tenantId}/members`">返回会员名单</router-link></div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="busy" role="status">正在读取车主详情…</p>
    <el-button v-if="error && !profile" :disabled="busy" @click="load()">重新读取</el-button>
    <template v-if="profile">
      <section class="panel" aria-label="车主资料">
        <h2>{{ profile.operatorName }} · 车主 {{ profile.member.ownerId }}</h2>
        <p>手机号 {{ profile.member.maskedPhone }} · 成长等级 {{ profile.levelName ?? "未判级" }} · 成长值 {{ profile.member.balance }}</p>
        <p>仅展示本运营商业务数据；成长等级不等同于付费会员资格。</p>
      </section>
      <section class="panel" aria-label="本运营商累计消费">
        <h2>本运营商累计消费与退款</h2>
        <MemberSpendingSummary :stats="profile.spending" />
      </section>
      <section class="panel" aria-label="本运营商充电记录">
        <h2>本运营商充电记录</h2>
        <p v-if="!profile.orders.items.length">暂无本运营商充电记录。</p>
        <div v-else class="table-scroll"><table>
          <thead><tr><th scope="col">订单号</th><th scope="col">下单时站点</th><th scope="col">创建时间（北京时间）</th>
            <th scope="col">订单状态</th><th scope="col">支付状态</th><th scope="col">实收（元，未扣退款）</th></tr></thead>
          <tbody><tr v-for="order in profile.orders.items" :key="order.id">
            <td>{{ order.orderNo }}</td><td>{{ order.stationName }}</td><td>{{ orderTime(order.createdAt) }}</td>
            <td>{{ orderStates[order.state] ?? order.state }}</td><td>{{ paymentStates[order.paymentState] ?? order.paymentState }}</td>
            <td>{{ order.paidAmount ?? "—" }}</td>
          </tr></tbody>
        </table></div>
        <el-button v-if="profile.orders.nextBeforeId" :disabled="busy" @click="load(true)">加载更多充电记录</el-button>
      </section>
      <OperatorMemberBenefits :key="endpoint" :endpoint="endpoint" @denied="deny" />
      <OperatorMemberActivity :key="`${endpoint}/activity`" :endpoint="endpoint" @denied="deny" />
    </template>
  </main>
</template>

<style scoped>
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; }
th, td { padding: 0.5rem; text-align: left; border-bottom: 1px solid var(--el-border-color-light); white-space: nowrap; }
</style>
