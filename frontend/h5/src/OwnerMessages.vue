<script setup lang="ts">
import axios from "axios";
import { Button as VanButton } from "vant";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import GuestLoginLink from "./GuestLoginLink.vue";
import { ownerHeaders, ownerTokenKey } from "./orders";

const labels = {
  CHARGING_STARTED: "充电已开始", CHARGING_ENDED: "充电已结束",
  PAYMENT: "充电付款已入账", REFUND: "退款已入账",
};
interface Message {
  kind: keyof typeof labels;
  sourceId: string;
  orderNo: string;
  stationName: string;
  occurredAt: number;
  amount: string | null;
  readAt: number | null;
}
interface MessagePage { items: Message[]; unreadCount: number; nextCursor: string | null }

const signedIn = ref(!!sessionStorage.getItem(ownerTokenKey));
const page = ref<MessagePage | null>(null), pending = ref(false), error = ref("");
const formatter = new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai", dateStyle: "short", timeStyle: "short" });
let request: AbortController | undefined;

async function run(action: (config: { headers: ReturnType<typeof ownerHeaders>; signal: AbortSignal }) => Promise<() => void>) {
  if (!signedIn.value || pending.value) return;
  const { signal } = (request = new AbortController());
  const token = sessionStorage.getItem(ownerTokenKey);
  pending.value = true;
  error.value = "";
  try {
    const apply = await action({ headers: ownerHeaders(), signal });
    if (!signal.aborted && token === sessionStorage.getItem(ownerTokenKey)) apply();
  } catch (failure) {
    if (signal.aborted || token !== sessionStorage.getItem(ownerTokenKey)) return;
    if (axios.isAxiosError(failure) && failure.response?.status === 401) {
      sessionStorage.removeItem(ownerTokenKey);
      signedIn.value = false;
      page.value = null;
    } else error.value = errorText(failure);
  } finally {
    if (!signal.aborted) pending.value = false;
  }
}

function load(more = false) {
  const previous = page.value;
  if (more && !previous?.nextCursor) return;
  return run(async config => {
    const { data } = await api.get<ResponseBody<MessagePage>>("/owners/messages", {
      ...config, params: { cursor: more ? previous?.nextCursor : undefined },
    });
    return () => {
      page.value = more && previous
        ? { ...data.data, items: [...previous.items, ...data.data.items] }
        : data.data;
    };
  });
}

function markRead(item: Message) {
  if (item.readAt !== null) return;
  return run(async config => {
    const { data } = await api.put<ResponseBody<{ readAt: number }>>(
      `/owners/messages/${item.kind}/${encodeURIComponent(item.sourceId)}/read`, undefined, config,
    );
    return () => {
      if (!page.value) return;
      item.readAt = data.data.readAt;
      page.value.unreadCount = Math.max(0, page.value.unreadCount - 1);
    };
  });
}

onMounted(() => void load());
onBeforeUnmount(() => request?.abort());
</script>

<template>
  <main class="inbox">
    <router-link to="/account">返回车主账户</router-link>
    <header>
      <h1>消息中心</h1>
      <van-button v-if="signedIn" size="small" :disabled="pending" @click="load()">刷新</van-button>
    </header>
    <GuestLoginLink v-if="!signedIn" icon="bell" :to="{ path: '/account', query: { messages: '1' } }">
      登录车主账户查看消息
    </GuestLoginLink>
    <template v-else>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <p v-if="pending" role="status">正在处理…</p>
      <p v-if="page" aria-live="polite">{{ page.unreadCount }} 条未读</p>
      <p v-if="page && !page.items.length">暂无站内消息。</p>
      <ul v-if="page?.items.length" class="messages">
        <li v-for="item in page.items" :key="`${item.kind}:${item.sourceId}`">
          <div class="title"><strong>{{ labels[item.kind] }}</strong><span :class="{ unread: item.readAt === null }">{{ item.readAt === null ? "未读" : "已读" }}</span></div>
          <p>{{ item.stationName }}<template v-if="item.amount !== null"> · ¥{{ item.amount }}</template></p>
          <time :datetime="new Date(item.occurredAt).toISOString()">{{ formatter.format(item.occurredAt) }}（北京时间）</time>
          <div class="actions">
            <router-link :to="`/orders/${encodeURIComponent(item.orderNo)}`">查看订单</router-link>
            <van-button v-if="item.readAt === null" size="small" :disabled="pending" @click="markRead(item)">标记已读</van-button>
          </div>
        </li>
      </ul>
      <van-button v-if="page?.nextCursor" block :disabled="pending" @click="load(true)">加载更多</van-button>
    </template>
  </main>
</template>

<style scoped>
.inbox { display: grid; gap: 0.75rem; }
header, .title, .actions { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 0.5rem; }
.inbox h1, .inbox p { margin: 0; }
.messages { display: grid; gap: 0.75rem; padding: 0; margin: 0; list-style: none; }
.messages li { display: grid; gap: 0.5rem; padding: 0.875rem; background: var(--van-background-2, #fff); border: 1px solid var(--van-border-color); border-radius: 0.75rem; overflow-wrap: anywhere; }
.title span, time { font-size: 0.875rem; color: var(--van-text-color-2); }
.title .unread { color: var(--van-primary-color); font-weight: 600; }
</style>
