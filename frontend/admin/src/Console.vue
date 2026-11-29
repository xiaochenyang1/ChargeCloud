<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import {
  api,
  errorText,
  type Page,
  type ResponseBody,
  type Station,
} from "../../shared/api";
import Onboarding from "./Onboarding.vue";
import { useSession } from "./session";
const router = useRouter(),
  session = useSession(),
  error = ref(""),
  busy = ref(false);
const tab = ref("stations");
const access = ref<{
  platformAdmin: boolean;
  managedOperators: { id: string; name: string }[];
} | null>(null);
async function init() {
  error.value = "";
  try {
    access.value = (await api.get("/admin/me")).data.data;
    if (access.value?.platformAdmin) tab.value = "operators";
    await load();
  } catch (e) {
    error.value = errorText(e);
  }
}
const rows = ref<(Station & { published: boolean })[]>([]),
  cursor = ref<string | null>(null);
function logout() {
  session.clear();
  void router.replace("/login");
}
async function load(more = false) {
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<
      ResponseBody<Page<(typeof rows.value)[number]>>
    >("/admin/stations", { params: { afterId: more ? cursor.value : "0" } });
    rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
onMounted(init);
</script>
<template>
  <header class="top">
    <div class="brand">
      <span class="mark" aria-hidden="true">ϟ</span> 星能充
      <small>运营管理</small>
    </div>
    <button @click="logout">退出登录</button>
  </header>
  <main class="workspace">
    <nav v-if="access?.platformAdmin">
      <button
        :class="{ active: tab === 'operators' }"
        @click="tab = 'operators'"
      >
        运营商入驻</button
      ><button
        :class="{ active: tab === 'stations' }"
        @click="tab = 'stations'"
      >
        站点管理
      </button>
    </nav>
    <Onboarding v-if="tab === 'operators' && access?.platformAdmin" /><template
      v-else
    >
      <div class="heading">
        <h1>站点管理</h1>
        <button :disabled="busy" @click="access ? load() : init()">刷新</button>
      </div>
      <section class="panel">
        <p v-if="error" role="alert" class="error">{{ error }}</p>
        <p v-else-if="!rows.length">
          {{ busy ? "正在加载…" : "暂无获授权的站点。" }}
        </p>
        <article class="row" v-for="s in rows" :key="s.id">
          <div>
            <h2>{{ s.name }}</h2>
            <p>{{ s.city }} · {{ s.address }}</p>
          </div>
          <span class="status">{{ s.published ? "已发布" : "草稿" }}</span>
        </article>
        <button v-if="cursor" :disabled="busy" @click="load(true)">
          加载更多
        </button>
      </section>
    </template>
  </main>
</template>
