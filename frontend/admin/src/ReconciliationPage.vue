<script setup lang="ts">
import {
  ElButton,
  ElCheckbox,
  ElDatePicker,
  ElForm,
  ElFormItem,
  ElInput,
  ElTable,
  ElTableColumn,
  ElUpload,
  genFileId,
  type UploadInstance,
  type UploadRawFile,
  type UploadUserFile,
} from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { api, errorText } from "../../shared/api";
import FinanceMembershipPurchase from "./FinanceMembershipPurchase.vue";
interface Entry {
  membershipPurchaseNo?: string;
  kind: string;
  number: string;
  orderNo: string | null;
  stationId: string | null;
  localPaymentNo: string | null;
  localTradeNo: string | null;
  channelPaymentNo: string | null;
  channelTradeNo: string | null;
  channelState: string | null;
  recordedAt: number | null;
  verifiedAt: number | null;
  completedAt: number | null;
  localAmount: string | null;
  channelAmount: string | null;
  result: string;
  reason: string;
  reviewNote: string | null;
  evidenceHash: string | null;
}
interface Totals {
  membershipPaid: string;
  membershipPayments: number;
  paid: string;
  refunded: string;
  net: string;
}
interface Report {
  revision: number;
  differences: number;
  openDifferences: number;
  total: number;
  local: Totals;
  channel: Totals;
  items: Entry[];
}
interface Review {
  number: string;
  reviewer: string;
  reviewedAt: number;
  evidence: Entry;
  note: string;
}
const props = defineProps<{ tenantId: string; stationId?: string }>();
const day = ref(
  new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(
    Date.now() - 86400000,
  ),
);
const route = useRoute();
watch(
  () => route.query.day,
  (value) => {
    if (typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value))
      day.value = value;
  },
  { immediate: true },
);
const path = computed(
  () => `/admin/operators/${props.tenantId}/reconciliation/${day.value}`,
);
const report = ref<Report | null>(null),
  page = ref(1),
  differences = ref(false),
  error = ref(""),
  message = ref(""),
  saving = ref(false);
const uploads = ref<UploadUserFile[]>([]);
const file = computed(() => uploads.value[0]?.raw);
const upload = ref<UploadInstance>();
function replaceFile(files: File[]) {
  const replacement = files[0] as UploadRawFile | undefined;
  if (!upload.value || !replacement) return;
  upload.value.clearFiles();
  replacement.uid = genFileId();
  upload.value.handleStart(replacement);
}
const selection = ref<Entry | null>(null),
  note = ref("");
const history = ref<Review[]>([]),
  showHistory = ref(false),
  historyPage = ref(1);
let request: AbortController | undefined;
function clearFile() {
  uploads.value = [];
}
function timeInShanghai(ms: number | null) {
  return ms == null
    ? "—"
    : new Date(ms).toLocaleString("zh-CN", {
        timeZone: "Asia/Shanghai",
        hour12: false,
      });
}
async function load() {
  request?.abort();
  clearFile();
  const signal = (request = new AbortController()).signal;
  report.value = null;
  history.value = [];
  selection.value = null;
  note.value = "";
  error.value = "";
  if (!day.value) return;
  try {
    const r = await api.get(path.value, {
      params: {
        stationId: props.stationId,
        page: page.value,
        differencesOnly: differences.value,
      },
      signal,
    });
    if (signal.aborted) return;
    report.value = r.data.data;
    if (showHistory.value && !props.stationId) {
      const h = await api.get(`${path.value}/reviews`, {
        params: { page: historyPage.value },
        signal,
      });
      if (!signal.aborted) history.value = h.data.data;
    }
  } catch (e) {
    if (!signal.aborted) error.value = errorText(e);
  }
}
watch([day, () => props.tenantId, () => props.stationId], () => {
  clearFile();
  page.value = 1;
  historyPage.value = 1;
  showHistory.value = false;
  message.value = "";
});
watch(differences, () => {
  page.value = 1;
});
watch(
  [
    day,
    () => props.tenantId,
    () => props.stationId,
    page,
    differences,
    showHistory,
    historyPage,
  ],
  load,
  { immediate: true },
);
onBeforeUnmount(() => request?.abort());
async function submit(action: "import" | "review") {
  if (saving.value || !report.value) return;
  const url = path.value;
  saving.value = true;
  error.value = "";
  message.value = "";
  try {
    if (action === "import" && file.value) {
      const body = new FormData();
      body.append("file", file.value);
      await api.post(`${url}/statement`, body, {
        params: { expectedRevision: report.value.revision },
      });
      clearFile();
    } else if (action === "review" && selection.value) {
      const { kind, number, evidenceHash } = selection.value;
      await api.post(`${url}/reviews`, {
        kind,
        number,
        evidenceHash,
        note: note.value.trim(),
      });
    } else return;
    if (path.value === url) {
      message.value =
        action === "import" ? "渠道账单已导入。" : "差异处理结果已保存。";
      await load();
    }
  } catch (e) {
    if (path.value === url) error.value = errorText(e);
  } finally {
    saving.value = false;
  }
}
const labels: Record<string, string> = {
  MATCHED: "已对平",
  DIFFERENCE: "有差异",
  WAITING: "待导入",
};
</script>
<template>
  <main class="workspace">
    <div class="heading">
      <h1>{{ stationId ? "站点资金对账" : "运营商每日资金对账" }}</h1>
      <el-button :disabled="saving" @click="load">刷新</el-button>
    </div>
    <div class="actions">
      <el-form-item label-position="top" label="交易日（北京时间）">
        <el-date-picker
          v-model="day"
          :disabled="saving"
          type="date"
          format="YYYY-MM-DD"
          value-format="YYYY-MM-DD"
        />
      </el-form-item>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="message" class="notice" role="status">{{ message }}</p>
    <template v-if="report">
      <section class="panel">
        <div class="heading">
          <h2>资金汇总</h2>
          <span>
            {{
              report.revision
                ? `渠道账单第 ${report.revision} 版`
                : "尚未导入渠道账单"
            }}
          </span>
        </div>
        <el-table
          :data="[
            { label: '本地流水', flow: report.local },
            { label: '支付宝', flow: report.revision ? report.channel : null },
          ]"
        >
          <el-table-column label="来源" min-width="100">
            <template #default="{ row }">{{ row.label }}</template>
          </el-table-column>
          <el-table-column label="收款（元）" min-width="100">
            <template #default="{ row }">{{ row.flow?.paid ?? "—" }}</template>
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
          <el-table-column label="退款（元）" min-width="100">
            <template #default="{ row }">
              {{ row.flow?.refunded ?? "—" }}
            </template>
          </el-table-column>
          <el-table-column label="净收款（元）" min-width="100">
            <template #default="{ row }">{{ row.flow?.net ?? "—" }}</template>
          </el-table-column>
        </el-table>
        <el-form
          label-position="top"
          v-if="!stationId"
          @submit.prevent="submit('import')"
        >
          <el-form-item
            label-position="top"
            label="支付宝交易明细 CSV（本运营商单日文件，最多 1 MiB）"
          >
            <el-upload
              v-model:file-list="uploads"
              accept=".csv,text/csv"
              :auto-upload="false"
              :disabled="saving"
              ref="upload"
              :limit="1"
              :on-exceed="replaceFile"
            >
              <el-button :disabled="saving">选择 CSV 文件</el-button>
            </el-upload>
          </el-form-item>
          <el-button
            :disabled="!file || saving"
            type="primary"
            native-type="submit"
          >
            {{ report.revision ? "替换当日账单" : "导入账单" }}
          </el-button>
        </el-form>
      </section>
      <section class="panel">
        <div class="heading">
          <h2>逐笔流水</h2>
          <el-checkbox v-model="differences" :disabled="saving">
            仅看差异
          </el-checkbox>
        </div>
        <p v-if="report.revision">
          差异 {{ report.differences }} 笔，待处理
          {{ report.openDifferences }} 笔
        </p>
        <p v-if="!report.items.length">
          {{ differences ? "当前没有符合条件的差异。" : "当日暂无流水。" }}
        </p>
        <div class="scroll" v-else>
          <el-table :data="report.items">
            <el-table-column label="类型 / 业务单号" min-width="240">
              <template #default="{ row: e }">
                {{
                  e.kind === "PAYMENT"
                    ? e.membershipPurchaseNo
                      ? "会员支付"
                      : "支付"
                    : "退款"
                }}
                <small>{{ e.number }}</small>
                <router-link
                  v-if="e.stationId && e.orderNo"
                  :to="{
                    path: `/stations/${e.stationId}/billing`,
                    query: { order: e.orderNo },
                  }"
                >
                  查看原订单
                </router-link>
                <FinanceMembershipPurchase
                  v-if="!stationId && e.membershipPurchaseNo"
                  :key="tenantId + e.membershipPurchaseNo"
                  :tenant-id="tenantId"
                  :purchase-no="e.membershipPurchaseNo"
                />
              </template>
            </el-table-column>
            <el-table-column label="本地（元）" min-width="100">
              <template #default="{ row: e }">
                {{ e.localAmount ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column label="渠道（元）" min-width="100">
              <template #default="{ row: e }">
                {{ e.channelAmount ?? "—" }}
              </template>
            </el-table-column>
            <el-table-column label="核对结果" min-width="190">
              <template #default="{ row: e }">
                {{ labels[e.result] }}
                <small v-if="e.reason">{{ e.reason }}</small>
                <small v-if="e.reviewNote">处理结果：{{ e.reviewNote }}</small>
                <el-button
                  v-if="e.result === 'DIFFERENCE'"
                  :disabled="saving"
                  @click="
                    selection = e as Entry;
                    note = '';
                  "
                >
                  查看差异
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
        <div class="actions" v-if="page > 1 || report.total > 30">
          <el-button :disabled="page === 1 || saving" @click="page--">
            上一页
          </el-button>
          <span>第 {{ page }} 页</span>
          <el-button
            :disabled="page * 30 >= report.total || saving"
            @click="page++"
          >
            下一页
          </el-button>
        </div>
        <el-form
          label-position="top"
          v-if="selection"
          @submit.prevent="submit('review')"
        >
          <h3>差异详情</h3>
          <p>{{ selection.number }} · {{ selection.reason }}</p>
          <p>
            本地支付单 / 渠道交易号：{{ selection.localPaymentNo ?? "—" }} /
            {{ selection.localTradeNo ?? "—" }}
          </p>
          <p>
            账单支付单 / 渠道交易号：{{ selection.channelPaymentNo ?? "—" }} /
            {{ selection.channelTradeNo ?? "—" }} ·
            {{ selection.channelState ?? "—" }}
          </p>
          <p>
            本地入账 / 已验签交易时间（北京时间）：{{
              timeInShanghai(selection.recordedAt)
            }}
            / {{ timeInShanghai(selection.verifiedAt) }}
          </p>
          <p>
            渠道账单完成时间（北京时间）：{{
              timeInShanghai(selection.completedAt)
            }}
          </p>
          <template v-if="!stationId && !selection.reviewNote">
            <el-form-item label-position="top" label="处理说明">
              <el-input
                required
                maxlength="200"
                v-model="note"
                type="textarea"
              />
            </el-form-item>
            <el-button
              type="primary"
              :disabled="saving || !note.trim()"
              native-type="submit"
            >
              保存处理结果
            </el-button>
          </template>
        </el-form>
      </section>
      <section v-if="!stationId" class="panel">
        <el-button @click="showHistory = !showHistory" :disabled="saving">
          {{ showHistory ? "收起处理历史" : "查看处理历史" }}
        </el-button>
        <template v-if="showHistory">
          <p v-if="!history.length">暂无处理记录。</p>
          <article
            v-for="r in history"
            :key="r.evidence.evidenceHash!"
            class="row"
          >
            <div>
              <strong>{{ r.number }}</strong>
              <p>
                {{ r.evidence.reason }} · 本地
                {{ r.evidence.localAmount ?? "—" }} 元 / 渠道
                {{ r.evidence.channelAmount ?? "—" }} 元
              </p>
              <p>
                {{ r.note }} · {{ r.reviewer }} ·
                {{ timeInShanghai(r.reviewedAt) }}
              </p>
            </div>
          </article>
          <div class="actions" v-if="historyPage > 1 || history.length === 30">
            <el-button :disabled="historyPage === 1" @click="historyPage--">
              上一页记录
            </el-button>
            <el-button :disabled="history.length < 30" @click="historyPage++">
              下一页记录
            </el-button>
          </div>
        </template>
      </section>
    </template>
    <p v-else-if="day && !error">正在读取对账数据…</p>
  </main>
</template>
<style scoped>
.panel + .panel {
  margin-top: 16px;
}
h2 {
  font-size: 19px;
  margin: 0;
}
small {
  display: block;
  margin: 4px 0;
  overflow-wrap: anywhere;
}
form {
  margin-top: 16px;
  overflow-wrap: anywhere;
}
.scroll {
  overflow-x: auto;
}
.filter {
  display: flex;
  align-items: center;
  margin: 0;
}
</style>
