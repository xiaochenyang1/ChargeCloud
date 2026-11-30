<script setup lang="ts">
import { Button as VanButton } from "vant";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { api, errorText, type Page, type ResponseBody } from "../../shared/api";
import type { LevelGuide } from "../../shared/membershipLevels";

const route = useRoute();
const scope = computed(() => {
  const value = route.query.tenantId;
  return value === undefined
    ? undefined
    : typeof value === "string" && /^[1-9]\d{0,18}$/.test(value)
      ? value
      : null;
});
const guides = ref<LevelGuide[]>([]),
  cursor = ref<string | null>(null),
  busy = ref(false),
  error = ref("");
let request: AbortController | undefined;
async function load(more = false) {
  request?.abort();
  const signal = (request = new AbortController()).signal;
  if (!more) {
    guides.value = [];
    cursor.value = null;
  }
  if (scope.value === null) {
    busy.value = false;
    error.value = "运营商编号无效，请查看全部运营商。";
    return;
  }
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<Page<LevelGuide>>>(
      "/membership-levels",
      {
        params: {
          tenantId: scope.value,
          afterId: more ? cursor.value : undefined,
        },
        signal,
      },
    );
    if (signal.aborted) return;
    guides.value = more
      ? guides.value.concat(data.data.items)
      : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
watch(scope, () => load(), { immediate: true });
onBeforeUnmount(() => request?.abort());
</script>
<template>
  <main class="level-guide">
    <router-link
      :to="{
        path: '/membership-plans',
        query: { tenantId: scope || undefined },
      }"
      >查看会员套餐</router-link
    >
    <header>
      <h1>会员等级说明</h1>
      <van-button :disabled="busy" @click="load()">刷新</van-button>
    </header>
    <p>
      这里展示各运营商公布的成长值门槛，不代表你的个人等级。积分余额不是成长值。
    </p>
    <p>
      <router-link
        :to="{ path: '/growth', query: { tenantId: scope || undefined } }"
        >查看我的成长值</router-link
      >
    </p>
    <p>
      <router-link
        :to="{
          path: '/membership-progress',
          query: { tenantId: scope || undefined },
        }"
        >查看我的会员等级</router-link
      >
    </p>
    <router-link v-if="scope !== undefined" to="/membership-levels"
      >查看全部运营商</router-link
    >
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-else-if="busy" role="status">正在读取说明…</p>
    <p v-else-if="!guides.length">
      {{ scope ? "该运营商暂无公开的等级说明。" : "暂无运营商发布等级说明。" }}
    </p>
    <article v-for="guide in guides" :key="guide.tenantId">
      <header>
        <h2>{{ guide.operatorName }}</h2>
        <span>版本 {{ guide.revision }}</span>
      </header>
      <router-link
        v-if="!scope"
        :to="{
          path: '/membership-levels',
          query: { tenantId: guide.tenantId },
        }"
        >只看本运营商</router-link
      >
      <ol>
        <li v-for="level in guide.levels" :key="level.rank">
          <strong>{{ level.name }}</strong> · {{ level.minGrowth }} 成长值起
          <p>{{ level.description }}</p>
        </li>
      </ol>
    </article>
    <van-button v-if="cursor" block :disabled="busy" @click="load(true)"
      >加载更多运营商</van-button
    >
  </main>
</template>
<style scoped>
.level-guide {
  max-width: 560px;
  margin: auto;
  padding: 24px 18px;
  overflow-wrap: anywhere;
}
article {
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
  padding: 16px;
  margin: 16px 0;
}
header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
header span {
  flex-shrink: 0;
}
ol {
  padding-inline-start: 1.5rem;
}
li p {
  white-space: pre-line;
}
a {
  color: var(--brand);
}
</style>
