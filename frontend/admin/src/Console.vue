<script setup lang="ts">
import {
  ElButton,
  ElDialog,
  ElDropdown,
  ElDropdownItem,
  ElDropdownMenu,
  ElSegmented,
  ElTag,
} from "element-plus";
import { defineAsyncComponent, onMounted, ref } from "vue";
import {
  api,
  errorText,
  type Page,
  type ResponseBody,
  type AdminStation,
  type Operator,
} from "../../shared/api";
import StationManagers from "./StationManagers.vue";
import Onboarding from "./Onboarding.vue";
const StationForm = defineAsyncComponent(() => import("./StationForm.vue"));
const StationCouponCampaigns = defineAsyncComponent(
  () => import("./StationCouponCampaigns.vue"),
);
const error = ref(""),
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
  couponDialog = ref(false),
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
function manageCoupons(station: AdminStation) {
  selected.value = station;
  couponDialog.value = true;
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
  <main class="workspace">
    <nav
      class="console-switch"
      v-if="access?.platformAdmin"
      aria-label="管理范围"
    >
      <el-segmented
        v-model="tab"
        :options="[
          { label: '运营商入驻', value: 'operators' },
          { label: '站点管理', value: 'stations' },
        ]"
      />
    </nav>
    <Onboarding v-if="tab === 'operators' && access?.platformAdmin" />
    <template v-else>
      <div class="heading">
        <h1>站点管理</h1>
        <div class="actions">
          <router-link class="action" to="/operations-dashboard">运营工作台</router-link>
          <router-link class="action" to="/orders">充电订单</router-link>
          <el-button :disabled="busy" @click="access ? load() : init()">
            刷新
          </el-button>
          <el-button
            v-if="access?.managedOperators.length"
            type="primary"
            @click="edit(null)"
          >
            新建站点
          </el-button>
        </div>
      </div>
      <section
        v-if="access?.managedOperators.length"
        class="operator-services"
        aria-label="运营商服务"
      >
        <article v-for="operator in access.managedOperators" :key="operator.id">
          <h2>{{ operator.name }}</h2>
          <div class="actions">
            <router-link
              class="action"
              :to="`/operators/${operator.id}/membership-plans`"
            >
              会员套餐
            </router-link>
            <router-link
              class="action"
              :to="`/operators/${operator.id}/members`"
              >会员列表</router-link
            >
            <router-link
              class="action"
              :to="`/operators/${operator.id}/membership-levels`"
            >
              会员等级
            </router-link>
            <router-link
              class="action"
              :to="`/operators/${operator.id}/growth-rules`"
              >成长值规则</router-link
            >
            <router-link
              class="action"
              :to="`/operators/${operator.id}/point-rules`"
            >
              会员积分规则
            </router-link>
            <router-link
              class="action"
              :to="`/operators/${operator.id}/finance`"
            >
              每日资金对账
            </router-link>
            <router-link
              class="action"
              :to="`/operators/${operator.id}/reports`"
            >
              财务报表
            </router-link>
            <router-link
              class="action"
              :to="`/operators/${operator.id}/operations`"
            >
              多站运营统计
            </router-link>
            <router-link class="action" :to="`/operators/${operator.id}/member-conversion`">
              会员转化分析
            </router-link>
            <router-link class="action" :to="`/operators/${operator.id}/customer-growth`">
              用户增长分析
            </router-link>
            <router-link class="action" :to="`/operators/${operator.id}/admin-accounts`">
              后台管理员管理
            </router-link>
            <router-link class="action" :to="`/operators/${operator.id}/operation-audit`">
              操作审计
            </router-link>
            <router-link class="action" :to="`/operators/${operator.id}/login-audit`">
              登录审计
            </router-link>
            <router-link class="action" :to="`/operators/${operator.id}/request-audit`">
              访问与异常日志
            </router-link>
          </div>
        </article>
      </section>
      <p role="status" class="notice" v-if="notice">{{ notice }}</p>
      <section class="panel">
        <p v-if="error" role="alert" class="error">{{ error }}</p>
        <p v-else-if="!rows.length">
          {{ busy ? "正在加载…" : "暂无获授权的站点。" }}
        </p>
        <article class="row" v-for="s in rows" :key="s.id">
          <div>
            <div class="station-title">
              <h2>{{ s.name }}</h2>
              <el-tag
                round
                effect="light"
                :type="s.published ? 'success' : 'info'"
              >
                {{ s.published ? "已发布" : "草稿" }}
              </el-tag>
            </div>
            <p>
              {{ s.city }} · {{ s.address }} ·
              {{ s.operatingStatus === "OPEN" ? "营业" : "暂停营业" }}
            </p>
          </div>
          <div class="actions">
            <router-link class="action" :to="`/stations/${s.id}/equipment`">
              设备与充电枪
            </router-link>
            <router-link class="action" :to="`/stations/${s.id}/billing`">
              订单核账
            </router-link>
            <el-button v-if="canEdit(s)" @click="edit(s)">编辑</el-button>
            <el-dropdown trigger="click">
              <el-button>更多操作</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item
                    @click="$router.push(`/stations/${s.id}/pricing`)"
                  >
                    站点计费
                  </el-dropdown-item>
                  <el-dropdown-item
                    @click="
                      $router.push(`/operators/${s.tenantId}/finance/${s.id}`)
                    "
                  >
                    站点资金对账
                  </el-dropdown-item>
                  <el-dropdown-item
                    @click="
                      $router.push(`/operators/${s.tenantId}/reports/${s.id}`)
                    "
                  >
                    站点财务报表
                  </el-dropdown-item>
                  <el-dropdown-item v-if="canEdit(s)" @click="manageCoupons(s)">
                    站点领券活动
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/device-alarms`)">
                    设备告警
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/device-operation-logs`)">
                    设备操作日志
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/fault-tickets`)">
                    故障工单
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/operations`)">
                    运营统计
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/device-utilization`)">
                    设备利用率
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/tariff-analysis`)">
                    峰谷时段分析
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/coupon-analysis`)">
                    优惠券使用分析
                  </el-dropdown-item>
                  <el-dropdown-item @click="$router.push(`/stations/${s.id}/fault-statistics`)">
                    设备故障统计
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="canEdit(s)"
                    divided
                    @click="manage(s)"
                  >
                    分配站长
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="canEdit(s)"
                    :disabled="busy"
                    @click="publish(s)"
                  >
                    {{ s.published ? "撤回" : "发布" }}
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </article>
        <el-button v-if="cursor" :disabled="busy" @click="load(true)">
          加载更多
        </el-button>
      </section>
    </template>
    <el-dialog
      v-model="editor"
      destroy-on-close
      :title="selected ? '编辑站点' : '新建站点'"
      width="580px"
    >
      <StationForm
        v-if="editor && access"
        :station="selected"
        :operators="access.managedOperators"
        @saved="saved"
      />
    </el-dialog>
    <el-dialog
      v-model="couponDialog"
      destroy-on-close
      :title="'站点领券活动 · ' + (selected?.name || '')"
      width="min(620px, 95vw)"
    >
      <StationCouponCampaigns
        v-if="couponDialog && selected"
        :key="selected.id"
        :station-id="selected.id"
        :tenant-id="selected.tenantId"
      />
    </el-dialog>
    <el-dialog
      v-model="managerDialog"
      destroy-on-close
      :title="'分配站长 · ' + (selected?.name || '')"
      width="460px"
    >
      <StationManagers
        v-if="managerDialog && selected"
        :station-id="selected.id"
      />
    </el-dialog>
  </main>
</template>
