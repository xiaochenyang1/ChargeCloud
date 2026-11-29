<script setup lang="ts">
import LiveMeter from "./LiveMeter.vue";
import { ref, watch } from "vue";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { bandLabels } from "../../shared/pricing";
import { ownerTokenKey, ownerHeaders, states, type Order } from "./orders";
const props = defineProps<{ orderNo?: string }>();
const signedIn = ref(!!sessionStorage.getItem(ownerTokenKey)),
  error = ref(""),
  retry = ref(0),
  busy = ref(false);
const order = ref<Order | null>(null),
  rows = ref<Order[]>([]),
  cursor = ref<string | null>(null);
const more = ref(false);
watch(
  [() => props.orderNo, retry, more],
  ([number], _, cleanup) => {
    const controller = new AbortController();
    let timer = 0;
    cleanup(() => {
      controller.abort();
      clearTimeout(timer);
    });
    if (!signedIn.value) return;
    const append = more.value && !number && !!cursor.value;
    if (!append) {
      order.value = null;
      rows.value = [];
      cursor.value = null;
    }
    async function load() {
      busy.value = true;
      error.value = "";
      const config = { headers: ownerHeaders(), signal: controller.signal };
      try {
        if (number) {
          order.value = (
            await api.get<ResponseBody<Order>>(
              `/owners/orders/${encodeURIComponent(number)}`,
              config,
            )
          ).data.data;
        } else {
          const page = (
            await api.get<
              ResponseBody<{ items: Order[]; nextBeforeId: string | null }>
            >("/owners/orders", {
              ...config,
              params: { beforeId: append ? cursor.value : undefined },
            })
          ).data.data;
          rows.value = append ? rows.value.concat(page.items) : page.items;
          cursor.value = page.nextBeforeId;
        }
      } catch (e) {
        if (controller.signal.aborted) return;
        if (axios.isAxiosError(e) && e.response?.status === 401) {
          signedIn.value = false;
          sessionStorage.removeItem(ownerTokenKey);
        } else error.value = errorText(e);
      } finally {
        if (!controller.signal.aborted) busy.value = false;
      }
      if (
        number &&
        signedIn.value &&
        !controller.signal.aborted &&
        order.value &&
        ["PENDING_START", "VERIFYING", "CHARGING"].includes(order.value.state)
      )
        timer = window.setTimeout(load, 2500);
    }
    void load();
  },
  { immediate: true },
);
function sessionExpired() {
  signedIn.value = false;
  sessionStorage.removeItem(ownerTokenKey);
}
function loadMore() {
  if (!busy.value) {
    more.value = true;
    retry.value++;
  }
}
function refresh() {
  more.value = false;
  retry.value++;
}
</script>
<template>
  <main class="orders">
    <router-link :to="orderNo ? '/orders' : '/account'">{{
      orderNo ? "返回我的订单" : "返回车主账户"
    }}</router-link>
    <h1>{{ orderNo ? "充电订单详情" : "我的充电订单" }}</h1>
    <p v-if="!signedIn">
      <router-link :to="{ path: '/account', query: { orders: '1' } }"
        >登录车主账户查看订单</router-link
      >
    </p>
    <template v-else>
      <section v-if="order" aria-live="polite">
        <h2>{{ states[order.state] }}</h2>
        <p v-if="order.state === 'PENDING_START'">
          {{
            order.acknowledged
              ? "设备已收到指令，等待确认供电。"
              : "正在等待设备接收启动指令。"
          }}
        </p>
        <p v-if="order.state === 'VERIFYING'">
          枪位已为本单保留。系统正在查询设备，请稍后查看。
        </p>
        <p v-if="order.reason">{{ order.reason }}</p>
        <LiveMeter
          v-if="order.startedAt != null || order.state === 'AWAITING_REVIEW'"
          :key="order.orderNo"
          :order-no="order.orderNo"
          @unauthorized="sessionExpired"
        />
        <dl>
          <dt>站点</dt>
          <dd>{{ order.stationName }}</dd>
          <dt>设备 / 枪号</dt>
          <dd>{{ order.deviceCode }} / {{ order.gunNo }}</dd>
          <dt>订单号</dt>
          <dd>{{ order.orderNo }}</dd>
          <dt>建单时间</dt>
          <dd>{{ new Date(order.createdAt).toLocaleString() }}</dd>
          <dt>建单费率</dt>
          <dd>
            {{ bandLabels[order.band] }} · 电费 {{ order.electricityRate }} +
            服务费 {{ order.serviceRate }} 元/度
          </dd>
          <template v-if="order.startedAt != null"
            ><dt>开始供电</dt>
            <dd>{{ new Date(order.startedAt).toLocaleString() }}</dd>
            <dt>起始电表读数</dt>
            <dd>{{ order.startMeterKwh }} kWh</dd></template
          >
        </dl>
      </section>
      <template v-if="!orderNo"
        ><section v-for="row in rows" :key="row.orderNo">
          <router-link :to="`/orders/${row.orderNo}`"
            ><strong
              >{{ row.stationName }} · {{ row.gunNo }} 号枪</strong
            ></router-link
          >
          <p>
            {{ states[row.state] }} ·
            {{ new Date(row.createdAt).toLocaleString() }}
          </p>
        </section>
        <p v-if="!busy && !error && !rows.length">暂无充电订单。</p>
        <button v-if="cursor" :disabled="busy" @click="loadMore">
          加载更多
        </button></template
      >
      <p v-if="busy && !order && !rows.length">正在读取订单…</p>
      <p v-if="error" class="error" role="alert">
        {{ error }} <button @click="refresh">重试</button>
      </p></template
    >
  </main>
</template>
<style scoped>
.orders {
  max-width: 560px;
  margin: auto;
  padding: 28px 20px;
}
.orders a {
  color: var(--brand);
}
.orders h1 {
  margin: 24px 0 16px;
}
.orders section {
  padding: 20px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
  margin-bottom: 12px;
}
.orders h2 {
  color: var(--brand);
  margin: 0;
}
.orders dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 14px;
  font-size: 14px;
}
.orders dt {
  color: #55716a;
}
.orders dd {
  margin: 0;
  text-align: right;
  overflow-wrap: anywhere;
}
</style>
