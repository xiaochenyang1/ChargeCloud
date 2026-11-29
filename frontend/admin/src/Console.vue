<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import {
  api,
  errorText,
  type Page,
  type ResponseBody,
  type AdminStation,
  type Operator,
} from "../../shared/api";
import { ElDialog } from "element-plus";
import "element-plus/es/components/dialog/style/css";
import StationForm from "./StationForm.vue";
import StationManagers from "./StationManagers.vue";
import Onboarding from "./Onboarding.vue";
import { useSession } from "./session";
const router = useRouter(),
  session = useSession(),
  error = ref(""),
  busy = ref(false);
const tab = ref("stations");
const access = ref<{
  platformAdmin: boolean;
  managedOperators: Operator[];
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
const editor = ref(false),
  managerDialog = ref(false),
  selected = ref<AdminStation | null>(null);
const notice = ref("");
function edit(station: AdminStation | null) {
  selected.value = station;
  editor.value = true;
}
function manage(station: AdminStation) {
  selected.value = station;
  managerDialog.value = true;
}
function canEdit(station: AdminStation) {
  return access.value?.managedOperators.some((t) => t.id === station.tenantId);
}
async function saved() {
  editor.value = false;
  notice.value = selected.value ? "站点资料已更新。" : "站点草稿已创建。";
  await load();
}
async function publish(station: AdminStation) {
  busy.value = true;
  error.value = "";
  notice.value = "";
  try {
    const { data } = await api.put<ResponseBody<AdminStation>>(
      `/admin/stations/${station.id}/publication`,
      { published: !station.published },
    );
    rows.value = rows.value.map((s) => (s.id === station.id ? data.data : s));
    notice.value = data.data.published ? "站点已发布。" : "站点已撤回。";
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
const rows = ref<AdminStation[]>([]),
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
        <div class="actions">
          <button :disabled="busy" @click="access ? load() : init()">
            刷新</button
          ><button
            v-if="access?.managedOperators.length"
            class="primary"
            @click="edit(null)"
          >
            新建站点
          </button>
        </div>
      </div>
      <div class="actions" v-if="access?.managedOperators.length">
        <template v-for="operator in access.managedOperators" :key="operator.id">
          <router-link class="action" :to="`/operators/${operator.id}/membership-plans`">
            {{ operator.name }} · 会员套餐
          </router-link>
          <router-link class="action" :to="`/operators/${operator.id}/finance`">
            {{ operator.name }} · 每日资金对账
          </router-link>
          <router-link class="action" :to="`/operators/${operator.id}/reports`">
            {{ operator.name }} · 财务报表
          </router-link>
        </template>
      </div>
      <p role="status" class="notice" v-if="notice">{{ notice }}</p>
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
          <div class="actions">
            <span class="status"
              >{{ s.published ? "已发布" : "草稿" }} ·
              {{ s.operatingStatus === "OPEN" ? "营业" : "暂停营业" }}</span
            ><router-link class="action" :to="`/stations/${s.id}/equipment`"
              >设备与充电枪</router-link
            ><router-link class="action" :to="`/stations/${s.id}/pricing`"
              >站点计费</router-link
            ><router-link class="action" :to="`/stations/${s.id}/billing`"
              >订单核账</router-link
            ><router-link class="action" :to="`/operators/${s.tenantId}/finance/${s.id}`">站点资金对账</router-link
            ><router-link class="action" :to="`/operators/${s.tenantId}/reports/${s.id}`">站点财务报表</router-link
            ><template v-if="canEdit(s)"
              ><button @click="edit(s)">编辑</button
              ><button @click="manage(s)">分配站长</button
              ><button :disabled="busy" @click="publish(s)">
                {{ s.published ? "撤回" : "发布" }}
              </button></template
            >
          </div>
        </article>
        <button v-if="cursor" :disabled="busy" @click="load(true)">
          加载更多
        </button>
      </section>
    </template>
    <el-dialog
      v-model="editor"
      destroy-on-close
      :title="selected ? '编辑站点' : '新建站点'"
      width="580px"
      ><StationForm
        v-if="editor && access"
        :station="selected"
        :operators="access.managedOperators"
        @saved="saved"
    /></el-dialog>
    <el-dialog
      v-model="managerDialog"
      destroy-on-close
      :title="'分配站长 · ' + (selected?.name || '')"
      width="460px"
      ><StationManagers
        v-if="managerDialog && selected"
        :station-id="selected.id"
    /></el-dialog>
  </main>
</template>
