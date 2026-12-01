<script setup lang="ts">
import axios from "axios";
import { Button as VanButton } from "vant";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { api, errorText, type Page, type ResponseBody } from "../../shared/api";
import type { MembershipLevel } from "../../shared/membershipLevels";
import GuestLoginLink from "./GuestLoginLink.vue";
import LevelBenefitsPanel from "./LevelBenefitsPanel.vue";
import { ownerHeaders, ownerTokenKey } from "./orders";

interface LevelProgress {
  tenantId: string;
  operatorName: string;
  revision: number;
  balance: string;
  currentLevel: MembershipLevel;
  nextLevel:
    | (Pick<MembershipLevel, "rank" | "name" | "minGrowth"> & {
        remainingGrowth: string;
      })
    | null;
}
const route = useRoute();
const scope = computed(() => {
  const value = route.query.tenantId;
  if (value === undefined) return undefined;
  return typeof value === "string" &&
    /^[1-9]\d{0,18}$/.test(value) &&
    (value.length < 19 || value <= "9223372036854775807")
    ? value
    : null;
});
const filters = computed(() => ({ tenantId: scope.value || undefined }));
const signedIn = ref(!!sessionStorage.getItem(ownerTokenKey));
const rows = ref<LevelProgress[]>([]),
  cursor = ref<string | null>(null);
const busy = ref(false),
  error = ref("");
let request: AbortController | undefined;
const expanded = ref<string | null>(null);

function clear() {
  expanded.value = null;
  rows.value = [];
  cursor.value = null;
}
function expired() {
  request?.abort();
  sessionStorage.removeItem(ownerTokenKey);
  signedIn.value = false;
  busy.value = false;
  clear();
}
async function load(more = false) {
  if (more && (busy.value || !cursor.value)) return;
  request?.abort();
  const signal = (request = new AbortController()).signal;
  if (!more) clear();
  error.value = "";
  busy.value = false;
  if (scope.value === null || !signedIn.value) return;
  busy.value = true;
  try {
    const { data } = await api.get<ResponseBody<Page<LevelProgress>>>(
      "/owners/membership-levels",
      {
        headers: ownerHeaders(),
        params: { ...filters.value, afterId: more ? cursor.value : undefined },
        signal,
      },
    );
    if (signal.aborted) return;
    rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (cause) {
    if (signal.aborted) return;
    if (axios.isAxiosError(cause) && cause.response?.status === 401) {
      expired();
    } else error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
watch(scope, () => load(), { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>

<template>
  <main class="level-progress">
    <router-link to="/account">返回车主账户</router-link>
    <header>
      <h1>我的会员等级</h1>
      <van-button
        v-if="signedIn && scope !== null"
        size="small"
        :disabled="busy"
        @click="load()"
        >刷新等级</van-button
      >
    </header>
    <p>
      等级按你在各运营商的成长值分别计算。退款或门槛调整后，等级可能下降；积分和付费会员有效期不参与判定。
    </p>
    <nav aria-label="等级相关服务">
      <router-link :to="{ path: '/membership-levels', query: filters }"
        >查看会员等级说明</router-link
      >
      <router-link :to="{ path: '/growth', query: filters }"
        >查看我的成长值</router-link
      >
      <router-link v-if="scope !== undefined" to="/membership-progress"
        >查看全部运营商</router-link
      >
    </nav>
    <p v-if="scope === null" role="alert">运营商编号无效，请查看全部运营商。</p>
    <GuestLoginLink
      v-else-if="!signedIn"
      icon="medal-o"
      :to="{ path: '/account', query: { levels: '1', ...filters } }"
      >登录查看我的会员等级</GuestLoginLink
    >
    <template v-else>
      <p v-if="error" role="alert">{{ error }}</p>
      <p v-else-if="busy" role="status">正在读取等级…</p>
      <p v-else-if="!rows.length">
        {{
          scope
            ? "该运营商暂无公开的等级说明，暂不能判定等级。"
            : "暂无运营商公开等级说明。"
        }}
      </p>
      <article v-for="row in rows" :key="row.tenantId">
        <header>
          <h2>{{ row.operatorName }}</h2>
          <small>说明版本 {{ row.revision }}</small>
        </header>
        <p>
          当前等级：<strong>{{ row.currentLevel.name }}</strong>
        </p>
        <p>成长值余额：{{ row.balance }}</p>
        <template v-if="row.nextLevel">
          <p>
            距「{{ row.nextLevel.name }}」还差
            <strong>{{ row.nextLevel.remainingGrowth }}</strong> 成长值
          </p>
          <progress
            :aria-label="`升至${row.nextLevel.name}的本级进度`"
            :max="row.nextLevel.minGrowth - row.currentLevel.minGrowth"
            :value="
              row.nextLevel.minGrowth -
              row.currentLevel.minGrowth -
              Number(row.nextLevel.remainingGrowth)
            "
          />
        </template>
        <p v-else class="highest">已达最高等级</p>
        <nav v-if="!scope" :aria-label="`${row.operatorName}等级筛选`">
          <router-link
            :to="{
              path: '/membership-progress',
              query: { tenantId: row.tenantId },
            }"
            >只看本运营商</router-link
          >
        </nav>
        <van-button size="small" :aria-expanded="expanded === row.tenantId" @click="expanded = expanded === row.tenantId ? null : row.tenantId">{{ expanded === row.tenantId ? '收起等级权益' : '查看等级权益' }}</van-button>
        <LevelBenefitsPanel v-if="expanded === row.tenantId" :tenant-id="row.tenantId" @expired="expired" />
      </article>
      <van-button v-if="cursor" block :disabled="busy" @click="load(true)"
        >加载更多运营商</van-button
      >
    </template>
  </main>
</template>

<style scoped>
.level-progress {
  max-width: 560px;
  margin: auto;
  padding: 24px 18px;
}
header,
nav {
  display: flex;
  align-items: center;
  gap: 8px 16px;
  flex-wrap: wrap;
}
header {
  justify-content: space-between;
}
header h2 {
  margin: 0;
}
a,
.highest {
  color: var(--brand);
}
article {
  margin: 16px 0;
  padding: 16px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: white;
}
progress {
  width: 100%;
  height: 8px;
  accent-color: var(--brand);
}
article nav {
  margin-top: 12px;
}
</style>
