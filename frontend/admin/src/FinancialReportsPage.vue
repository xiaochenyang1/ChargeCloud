<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from "vue";
import axios from "axios";
import { api, errorText } from "../../shared/api";
interface CashFlow {
  payments: number;
  refunds: number;
  membershipPayments: number;
  membershipPaid: string;
  paid: string;
  refunded: string;
  net: string;
}
interface Figures {
  local: CashFlow;
  channel: CashFlow | null;
  differences: number;
  openDifferences: number;
}
interface FinancialDay extends Figures {
  day: string;
  revision: number;
}
interface FinancialReport {
  period: string;
  scopeName: string;
  coveredDays: number;
  total: Figures;
  days: FinancialDay[];
}
const props = defineProps<{ tenantId: string; stationId?: string }>();
const yesterday = new Intl.DateTimeFormat("sv-SE", {
  timeZone: "Asia/Shanghai",
}).format(Date.now() - 86400000);
const day = ref(yesterday),
  month = ref(yesterday.slice(0, 7));
const mode = ref<"daily" | "monthly">("daily");
const period = computed(() =>
  mode.value === "daily" ? day.value : month.value,
);
const base = computed(
  () => `/admin/operators/${props.tenantId}/financial-reports`,
);
const reconcile = computed(
  () =>
    `/operators/${props.tenantId}/finance${props.stationId ? `/${props.stationId}` : ""}`,
);
const report = ref<FinancialReport | null>(null),
  error = ref(""),
  saving = ref(false),
  loading = ref(false);
let request: AbortController | undefined, download: AbortController | undefined;
function abort() {
  request?.abort();
  download?.abort();
}
async function load() {
  abort();
  const signal = (request = new AbortController()).signal;
  report.value = null;
  error.value = "";
  loading.value = !!period.value;
  if (!period.value) return;
  try {
    const { data } = await api.get(
      `${base.value}/${mode.value}/${period.value}`,
      { params: { stationId: props.stationId }, signal },
    );
    if (!signal.aborted) report.value = data.data;
  } catch (e) {
    if (!signal.aborted) error.value = errorText(e);
  } finally {
    if (!signal.aborted) loading.value = false;
  }
}
watch([base, () => props.stationId, mode, period], load, { immediate: true });
onBeforeUnmount(abort);
async function exportReport() {
  if (!report.value || saving.value) return;
  const signal = (download = new AbortController()).signal;
  const filename = `${report.value.scopeName}-${report.value.period}-财务报表.xlsx`;
  saving.value = true;
  error.value = "";
  try {
    const { data } = await api.get<Blob>(
      `${base.value}/export/${period.value}`,
      { responseType: "blob", params: { stationId: props.stationId }, signal },
    );
    if (signal.aborted) return;
    const url = URL.createObjectURL(data);
    const link = document.createElement("a");
    link.href = url;
    link.download = filename;
    link.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 1000);
  } catch (e) {
    let message = errorText(e);
    if (axios.isAxiosError(e) && e.response?.data instanceof Blob) {
      try {
        message = JSON.parse(await e.response.data.text()).message || message;
      } catch {
        /* Keep the HTTP fallback. */
      }
    }
    if (!signal.aborted) error.value = message;
  } finally {
    saving.value = false;
  }
}
</script>
<template>
  <main class="workspace">
    <router-link to="/">返回站点管理</router-link>
    <div class="heading">
      <h1>{{ stationId ? "站点财务报表" : "运营商财务报表" }}</h1>
      <div class="actions">
        <button @click="load" :disabled="loading || saving || !period">
          刷新</button
        ><button
          class="primary"
          @click="exportReport"
          :disabled="!report || saving"
        >
          {{ saving ? "正在导出…" : "导出 Excel" }}
        </button>
      </div>
    </div>
    <div class="actions">
      <label
        >报表类型<select v-model="mode">
          <option value="daily">日报</option>
          <option value="monthly">月报</option>
        </select></label
      >
      <label v-if="mode === 'daily'"
        >交易日（北京时间）<input type="date" v-model="day"
      /></label>
      <label v-else
        >月份（北京时间）<input type="month" v-model="month"
      /></label>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="loading" role="status">正在读取财务报表…</p>
    <template v-if="report">
      <section class="panel">
        <h2>{{ report.scopeName }} · {{ report.period }}</h2>
        <p>
          渠道账单已导入 {{ report.coveredDays }} /
          {{ report.days.length }} 天。渠道金额与差异只统计已导入日。
        </p>
        <div class="scroll">
          <table>
            <thead>
              <tr>
                <th>资金来源</th>
                <th>收款笔数</th>
                <th>收款（元）</th>
                <th v-if="!stationId">其中会员（笔 / 元）</th>
                <th>退款笔数</th>
                <th>退款（元）</th>
                <th>净收款（元）</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="row in [
                  { label: '本地流水', flow: report.total.local },
                  { label: '渠道成功流水', flow: report.total.channel },
                ]"
                :key="row.label"
              >
                <th>{{ row.label }}</th>
                <td>{{ row.flow?.payments ?? "—" }}</td>
                <td>{{ row.flow?.paid ?? "—" }}</td>
                <td v-if="!stationId">{{ row.flow ? `${row.flow.membershipPayments} / ${row.flow.membershipPaid}` : "—" }}</td>
                <td>{{ row.flow?.refunds ?? "—" }}</td>
                <td>{{ row.flow?.refunded ?? "—" }}</td>
                <td>{{ row.flow?.net ?? "—" }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-if="report.coveredDays">
          已导入日共有 {{ report.total.differences }} 笔差异，其中
          {{ report.total.openDifferences }} 笔待处理。
        </p>
      </section>
      <section class="panel">
        <h2>每日明细</h2>
        <div class="scroll">
          <table>
            <thead>
              <tr>
                <th>交易日</th>
                <th>渠道账单</th>
                <th>本地收款（元）</th>
                <th>本地退款（元）</th>
                <th>本地净收（元）</th>
                <th>渠道净收（元）</th>
                <th v-if="!stationId">本地会员收款（元）</th>
                <th v-if="!stationId">渠道会员收款（元）</th>
                <th>差异 / 待处理</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in report.days" :key="item.day">
                <td>
                  <router-link
                    :to="{ path: reconcile, query: { day: item.day } }"
                    :aria-label="`查看 ${item.day} 资金对账`"
                    >{{ item.day }}</router-link
                  >
                </td>
                <td>
                  {{ item.revision ? `第 ${item.revision} 版` : "待导入" }}
                </td>
                <td>{{ item.local.paid }}</td>
                <td>{{ item.local.refunded }}</td>
                <td>{{ item.local.net }}</td>
                <td>{{ item.channel?.net ?? "—" }}</td>
                <td v-if="!stationId">{{ item.local.membershipPaid }}</td>
                <td v-if="!stationId">{{ item.channel?.membershipPaid ?? "—" }}</td>
                <td>
                  {{
                    item.channel
                      ? `${item.differences} / ${item.openDifferences}`
                      : "—"
                  }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </main>
</template>
<style scoped>
.panel {
  margin-top: 20px;
}
h2 {
  margin-top: 0;
  font-size: 19px;
}
.scroll {
  overflow-x: auto;
}
table {
  width: 100%;
  border-collapse: collapse;
  font-variant-numeric: tabular-nums;
}
th,
td {
  padding: 9px;
  border-bottom: 1px solid var(--line);
  text-align: right;
  white-space: nowrap;
}
th:first-child,
td:first-child {
  text-align: left;
}
</style>
