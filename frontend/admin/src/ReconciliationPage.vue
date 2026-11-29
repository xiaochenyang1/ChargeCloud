<script setup lang="ts">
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
watch(() => route.query.day, (value) => {
  if (typeof value === "string" && /^\d{4}-\d{2}-\d{2}$/.test(value)) day.value = value;
}, {immediate: true});
const path = computed(
  () => `/admin/operators/${props.tenantId}/reconciliation/${day.value}`,
);
const report = ref<Report | null>(null),
  page = ref(1),
  differences = ref(false),
  error = ref(""),
  message = ref(""),
  saving = ref(false);
const file = ref<File>(),
  input = ref<HTMLInputElement>(),
  selection = ref<Entry | null>(null),
  note = ref("");
const history = ref<Review[]>([]),
  showHistory = ref(false),
  historyPage = ref(1);
let request: AbortController | undefined;
function clearFile() {
  file.value = undefined;
  if (input.value) input.value.value = "";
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
    <router-link to="/">返回站点管理</router-link>
    <div class="heading">
      <h1>{{ stationId ? "站点资金对账" : "运营商每日资金对账" }}</h1>
      <button :disabled="saving" @click="load">刷新</button>
    </div>
    <div class="actions">
      <label
        >交易日（北京时间）<input type="date" v-model="day" :disabled="saving"
      /></label>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="message" class="notice" role="status">{{ message }}</p>
    <template v-if="report"
      ><section class="panel">
        <div class="heading">
          <h2>资金汇总</h2>
          <span>{{
            report.revision
              ? `渠道账单第 ${report.revision} 版`
              : "尚未导入渠道账单"
          }}</span>
        </div>
        <table>
          <thead>
            <tr>
              <th>来源</th>
              <th>收款（元）</th>
              <th v-if="!stationId">其中会员（笔 / 元）</th>
              <th>退款（元）</th>
              <th>净收款（元）</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <th>本地流水</th>
              <td>{{ report.local.paid }}</td>
              <td v-if="!stationId">{{ report.local.membershipPayments }} / {{ report.local.membershipPaid }}</td>
              <td>{{ report.local.refunded }}</td>
              <td>{{ report.local.net }}</td>
            </tr>
            <tr>
              <th>支付宝</th>
              <td>{{ report.revision ? report.channel.paid : "—" }}</td>
              <td v-if="!stationId">{{ report.revision ? `${report.channel.membershipPayments} / ${report.channel.membershipPaid}` : "—" }}</td>
              <td>{{ report.revision ? report.channel.refunded : "—" }}</td>
              <td>{{ report.revision ? report.channel.net : "—" }}</td>
            </tr>
          </tbody>
        </table>
        <form v-if="!stationId" @submit.prevent="submit('import')">
          <label
            >支付宝交易明细 CSV（本运营商单日文件，最多 1 MiB）<input
              ref="input"
              type="file"
              accept=".csv,text/csv"
              :disabled="saving"
              @change="
                file = ($event.target as HTMLInputElement).files?.[0]
              " /></label
          ><button :disabled="!file || saving" class="primary">
            {{ report.revision ? "替换当日账单" : "导入账单" }}
          </button>
        </form>
      </section>
      <section class="panel">
        <div class="heading">
          <h2>逐笔流水</h2>
          <label class="filter"
            ><input
              type="checkbox"
              v-model="differences"
              :disabled="saving"
            />仅看差异</label
          >
        </div>
        <p v-if="report.revision">
          差异 {{ report.differences }} 笔，待处理
          {{ report.openDifferences }} 笔
        </p>
        <p v-if="!report.items.length">
          {{ differences ? "当前没有符合条件的差异。" : "当日暂无流水。" }}
        </p>
        <div class="scroll" v-else>
          <table>
            <thead>
              <tr>
                <th>类型 / 业务单号</th>
                <th>本地（元）</th>
                <th>渠道（元）</th>
                <th>核对结果</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="e in report.items" :key="e.kind + e.number">
                <td>
                  {{ e.kind === "PAYMENT" ? (e.membershipPurchaseNo ? "会员支付" : "支付") : "退款"
                  }}<small>{{ e.number }}</small
                  ><router-link
                    v-if="e.stationId && e.orderNo"
                    :to="{
                      path: `/stations/${e.stationId}/billing`,
                      query: { order: e.orderNo },
                    }"
                    >查看原订单</router-link>
                  <FinanceMembershipPurchase v-if="!stationId && e.membershipPurchaseNo" :key="tenantId + e.membershipPurchaseNo" :tenant-id="tenantId" :purchase-no="e.membershipPurchaseNo" />
                </td>
                <td>{{ e.localAmount ?? "—" }}</td>
                <td>{{ e.channelAmount ?? "—" }}</td>
                <td>
                  {{ labels[e.result]
                  }}<small v-if="e.reason">{{ e.reason }}</small
                  ><small v-if="e.reviewNote"
                    >处理结果：{{ e.reviewNote }}</small
                  ><button
                    v-if="e.result === 'DIFFERENCE'"
                    :disabled="saving"
                    @click="
                      selection = e;
                      note = '';
                    "
                  >
                    查看差异
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="actions" v-if="page > 1 || report.total > 30">
          <button :disabled="page === 1 || saving" @click="page--">
            上一页</button
          ><span>第 {{ page }} 页</span
          ><button
            :disabled="page * 30 >= report.total || saving"
            @click="page++"
          >
            下一页
          </button>
        </div>
        <form v-if="selection" @submit.prevent="submit('review')">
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
          <template v-if="!stationId && !selection.reviewNote"
            ><label
              >处理说明<textarea
                required
                maxlength="200"
                v-model="note"
              /></label
            ><button class="primary" :disabled="saving || !note.trim()">
              保存处理结果
            </button></template
          >
        </form>
      </section>
      <section v-if="!stationId" class="panel">
        <button @click="showHistory = !showHistory" :disabled="saving">
          {{ showHistory ? "收起处理历史" : "查看处理历史" }}</button><template
          v-if="showHistory"
          ><p v-if="!history.length">暂无处理记录。</p>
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
            <button :disabled="historyPage === 1" @click="historyPage--">
              上一页记录</button
            ><button :disabled="history.length < 30" @click="historyPage++">
              下一页记录
            </button>
          </div></template
        >
      </section></template
    >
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
table {
  border-collapse: collapse;
  width: 100%;
  text-align: left;
  font-variant-numeric: tabular-nums;
}
th,
td {
  padding: 10px;
  border-bottom: 1px solid var(--line);
  vertical-align: top;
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
.filter input {
  width: auto;
}
</style>
