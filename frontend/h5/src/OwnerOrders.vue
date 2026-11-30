<script setup lang="ts">
import { Button as VanButton } from "vant";
import GuestLoginLink from "./GuestLoginLink.vue";
import OwnerBill from "./OwnerBill.vue";
import LiveMeter from "./LiveMeter.vue";
import { ref, watch, onBeforeUnmount } from "vue";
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
const confirming = ref(false),
  stopping = ref(false),
  stopError = ref("");
let stopRequest: AbortController | undefined,
  detailVersion = 0;
function resetStop() {
  stopRequest?.abort();
  confirming.value = false;
  stopping.value = false;
  stopError.value = "";
}
watch(() => props.orderNo, resetStop);
onBeforeUnmount(resetStop);
async function submitStop() {
  const number = props.orderNo;
  if (!number || stopping.value) return;
  stopRequest = new AbortController();
  const signal = stopRequest.signal;
  stopping.value = true;
  stopError.value = "";
  try {
    const { data } = await api.post<ResponseBody<Order>>(
      `/owners/orders/${encodeURIComponent(number)}/stop`,
      null,
      { headers: ownerHeaders(), signal },
    );
    if (signal.aborted) return;
    if (order.value?.endedAt == null && !order.value?.stopAcknowledged) {
      detailVersion++;
      order.value = data.data;
    }
    confirming.value = false;
  } catch (e) {
    if (signal.aborted) return;
    if (axios.isAxiosError(e) && e.response?.status === 401) sessionExpired();
    else stopError.value = errorText(e);
  } finally {
    if (!signal.aborted) stopping.value = false;
  }
}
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
          const version = detailVersion;
          const latest = (
            await api.get<ResponseBody<Order>>(
              `/owners/orders/${encodeURIComponent(number)}`,
              config,
            )
          ).data.data;
          if (!controller.signal.aborted && detailVersion === version)
            order.value = latest;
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
        [
          "PENDING_START",
          "VERIFYING",
          "CHARGING",
          "STOPPING",
          "AWAITING_REVIEW",
          "PENDING_PAYMENT",
        ].includes(order.value.state)
      )
        timer = window.setTimeout(
          load,
          order.value?.state === "PENDING_PAYMENT"
            ? 10000
            : order.value?.state === "AWAITING_REVIEW"
              ? 6000
              : 2500,
        );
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
    <router-link
      v-if="orderNo && $route.query.from === 'wallet'"
      :to="{
        path: '/wallet',
        query: { tenantId: $route.query.tenantId, kind: $route.query.kind },
      }"
    >
      返回我的钱包
    </router-link>
    <router-link
      v-else-if="orderNo && $route.query.from === 'points'"
      :to="{ path: '/points', query: { tenantId: $route.query.tenantId } }"
      >返回我的积分</router-link
    >
    <router-link
      v-else-if="orderNo && $route.query.from === 'growth'"
      :to="{ path: '/growth', query: { tenantId: $route.query.tenantId } }"
      >返回我的成长值</router-link
    >
    <router-link v-else :to="orderNo ? '/orders' : '/account'">
      {{ orderNo ? "返回我的订单" : "返回车主账户" }}
    </router-link>
    <h1>{{ orderNo ? "充电订单详情" : "我的充电订单" }}</h1>
    <GuestLoginLink
      v-if="!signedIn"
      icon="orders-o"
      :to="{
        path: '/account',
        query: {
          orders: '1',
          orderNo,
          paymentReturn: $route.query.paymentReturn,
          ...($route.query.from === 'growth'
            ? { from: 'growth', tenantId: $route.query.tenantId }
            : {}),
        },
      }"
    >
      登录车主账户查看订单
    </GuestLoginLink>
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
          {{
            order.stopRequestedAt != null
              ? "停充请求已保存。系统正在核对设备会话，枪位仍为本单保留。"
              : "枪位已为本单保留。系统正在查询设备，请稍后查看。"
          }}
        </p>
        <p v-if="order.state === 'STOPPING'">
          {{
            order.stopAcknowledged
              ? "设备已收到停充指令，正在等待断电回执。"
              : "已请求停充，正在等待设备接收指令。"
          }}
        </p>
        <div
          v-if="
            order.stopRequestedAt == null &&
            order.startedAt != null &&
            ['CHARGING', 'VERIFYING'].includes(order.state)
          "
          class="stop-actions"
        >
          <van-button v-if="!confirming" @click="confirming = true">
            停止充电
          </van-button>
          <template v-else>
            <p>确认结束本次充电？设备实际断电前会继续计量。</p>
            <van-button
              type="danger"
              plain
              :disabled="stopping"
              @click="submitStop"
            >
              {{ stopping ? "正在提交…" : "确认停充" }}
            </van-button>
            <van-button
              :disabled="stopping"
              @click="
                confirming = false;
                stopError = '';
              "
            >
              继续充电
            </van-button>
            <p v-if="stopError" role="alert" class="error">{{ stopError }}</p>
          </template>
        </div>
        <p v-if="order.reason">{{ order.reason }}</p>
        <OwnerBill
          v-if="order.endedAt != null"
          :order-no="order.orderNo"
          :state="order.state"
          @paid="refresh"
          @unauthorized="sessionExpired"
        />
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
          <template v-if="order.startedAt != null">
            <dt>开始供电</dt>
            <dd>{{ new Date(order.startedAt).toLocaleString() }}</dd>
            <dt>起始电表读数</dt>
            <dd>{{ order.startMeterKwh }} kWh</dd>
          </template>
          <template v-if="order.endedAt != null">
            <dt>结束供电</dt>
            <dd>{{ new Date(order.endedAt).toLocaleString() }}</dd>
            <dt>最终电表读数</dt>
            <dd>
              {{
                order.endMeterKwh == null
                  ? "未取得，待核对"
                  : `${order.endMeterKwh} kWh`
              }}
              <span
                v-if="
                  order.endMeterKwh != null &&
                  order.startMeterKwh != null &&
                  order.endMeterKwh < order.startMeterKwh
                "
              >
                （低于起始读数，待核对）
              </span>
            </dd>
          </template>
        </dl>
      </section>
      <template v-if="!orderNo">
        <section v-for="row in rows" :key="row.orderNo">
          <router-link :to="`/orders/${row.orderNo}`">
            <strong>{{ row.stationName }} · {{ row.gunNo }} 号枪</strong>
          </router-link>
          <p>
            {{ states[row.state] }} ·
            {{ new Date(row.createdAt).toLocaleString() }}
          </p>
        </section>
        <p v-if="!busy && !error && !rows.length">暂无充电订单。</p>
        <van-button v-if="cursor" :disabled="busy" @click="loadMore">
          加载更多
        </van-button>
      </template>
      <p v-if="busy && !order && !rows.length">正在读取订单…</p>
      <p v-if="error" class="error" role="alert">
        {{ error }}
        <van-button @click="refresh">重试</van-button>
      </p>
    </template>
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
.stop-actions {
  margin: 16px 0;
}
.stop-actions .van-button + .van-button {
  margin-left: 12px;
}
.orders dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 14px;
  font-size: 14px;
}
.orders dt {
  color: var(--muted);
}
.orders dd {
  margin: 0;
  text-align: right;
  overflow-wrap: anywhere;
}
</style>
