<script setup lang="ts">
import {
  ElButton,
  ElDatePicker,
  ElFormItem,
  ElOption,
  ElSelect,
  ElTable,
  ElTableColumn,
} from "element-plus";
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
    <div class="heading">
      <h1>{{ stationId ? "站点财务报表" : "运营商财务报表" }}</h1>
      <div class="actions">
        <el-button @click="load" :disabled="loading || saving || !period">
          刷新
        </el-button>
        <el-button
          type="primary"
          @click="exportReport"
          :disabled="!report || saving"
        >
          {{ saving ? "正在导出…" : "导出 Excel" }}
        </el-button>
      </div>
    </div>
    <div class="actions">
      <el-form-item label-position="top" label="报表类型">
        <el-select v-model="mode">
          <el-option value="daily" label="日报" />
          <el-option value="monthly" label="月报" />
        </el-select>
      </el-form-item>
      <el-form-item
        label-position="top"
        label="交易日（北京时间）"
        v-if="mode === 'daily'"
      >
        <el-date-picker
          v-model="day"
          type="date"
          format="YYYY-MM-DD"
          value-format="YYYY-MM-DD"
        />
      </el-form-item>
      <el-form-item label-position="top" label="月份（北京时间）" v-else>
        <el-date-picker
          v-model="month"
          type="month"
          format="YYYY-MM"
          value-format="YYYY-MM"
        />
      </el-form-item>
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
          <el-table
            :data="[
              { label: '本地流水', flow: report.total.local },
              { label: '渠道成功流水', flow: report.total.channel },
            ]"
          >
            <el-table-column label="资金来源" min-width="100">
              <template #default="{ row }">{{ row.label }}</template>
            </el-table-column>
            <el-table-column label="收款笔数" min-width="100">
              <template #default="{ row }">
                {{ row.flow?.payments ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column label="收款（元）" min-width="100">
              <template #default="{ row }">
                {{ row.flow?.paid ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column
              v-if="!stationId"
              label="其中会员（笔 / 元）"
              min-width="142"
            >
              <template #default="{ row }">
                {{
                  row.flow
                    ? `${row.flow.membershipPayments} / ${row.flow.membershipPaid}`
                    : "—"
                }}
              </template>
            </el-table-column>
            <el-table-column label="退款笔数" min-width="100">
              <template #default="{ row }">
                {{ row.flow?.refunds ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column label="退款（元）" min-width="100">
              <template #default="{ row }">
                {{ row.flow?.refunded ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column label="净收款（元）" min-width="100">
              <template #default="{ row }">{{ row.flow?.net ?? "—" }}</template>
            </el-table-column>
          </el-table>
        </div>
        <p v-if="report.coveredDays">
          已导入日共有 {{ report.total.differences }} 笔差异，其中
          {{ report.total.openDifferences }} 笔待处理。
        </p>
      </section>
      <section class="panel">
        <h2>每日明细</h2>
        <div class="scroll">
          <el-table :data="report.days">
            <el-table-column label="交易日" min-width="118">
              <template #default="{ row: item }">
                <router-link
                  :to="{ path: reconcile, query: { day: item.day } }"
                  :aria-label="`查看 ${item.day} 资金对账`"
                >
                  {{ item.day }}
                </router-link>
              </template>
            </el-table-column>
            <el-table-column label="渠道账单" min-width="100">
              <template #default="{ row: item }">
                {{ item.revision ? `第 ${item.revision} 版` : "待导入" }}
              </template>
            </el-table-column>
            <el-table-column label="本地收款（元）" min-width="100">
              <template #default="{ row: item }">
                {{ item.local.paid }}
              </template>
            </el-table-column>
            <el-table-column label="本地退款（元）" min-width="100">
              <template #default="{ row: item }">
                {{ item.local.refunded }}
              </template>
            </el-table-column>
            <el-table-column label="本地净收（元）" min-width="100">
              <template #default="{ row: item }">{{ item.local.net }}</template>
            </el-table-column>
            <el-table-column label="渠道净收（元）" min-width="100">
              <template #default="{ row: item }">
                {{ item.channel?.net ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column
              v-if="!stationId"
              label="本地会员收款（元）"
              min-width="142"
            >
              <template #default="{ row: item }">
                {{ item.local.membershipPaid }}
              </template>
            </el-table-column>
            <el-table-column
              v-if="!stationId"
              label="渠道会员收款（元）"
              min-width="142"
            >
              <template #default="{ row: item }">
                {{ item.channel?.membershipPaid ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column label="差异 / 待处理" min-width="100">
              <template #default="{ row: item }">
                {{
                  item.channel
                    ? `${item.differences} / ${item.openDifferences}`
                    : "—"
                }}
              </template>
            </el-table-column>
          </el-table>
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
</style>
