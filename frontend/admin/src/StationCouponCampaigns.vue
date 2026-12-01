<script setup lang="ts">
import {
  ElButton,
  ElForm,
  ElFormItem,
  ElInput,
  ElPopconfirm,
} from "element-plus";
import axios from "axios";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import {
  couponLabel,
  couponRequest,
  restoreCouponDraft,
  couponThreshold,
  type CouponType,
  type CouponCampaign,
  type CouponPage,
} from "../../shared/couponCampaigns";
import { requestId } from "../../shared/requestId";
import CouponBenefitFields from "./CouponBenefitFields.vue";
import LevelBenefitEditor from "./LevelBenefitEditor.vue";

const props = defineProps<{ stationId: string; tenantId: string }>();
const base = `/admin/stations/${props.stationId}/coupon-campaigns`;
const draftKey = `starcharge:campaign:${props.stationId}`;
const blank = () => ({
  name: "",
  couponType: "FIXED" as CouponType,
  payPercent: "80",
  amount: "",
  minimumAmount: "0",
  quantity: "",
  claimDays: "7",
  validDays: "30",
  reserveForLevels: false,
  requestId: requestId(),
});
const form = ref(restoreCouponDraft(draftKey, blank())),
  rows = ref<CouponCampaign[]>([]),
  cursor = ref<string | null>(null);
const busy = ref(false),
  error = ref(""),
  notice = ref("");
const pending = ref(!!sessionStorage.getItem(draftKey));
const editing = ref<string | null>(null);
const controller = new AbortController();
const { signal } = controller;
async function read(more: boolean) {
  const { data } = await api.get<ResponseBody<CouponPage<CouponCampaign>>>(
    base,
    {
      params: { beforeId: more ? cursor.value : undefined },
      signal,
    },
  );
  rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
  cursor.value = data.data.nextBeforeId;
}
async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  notice.value = "";
  try {
    await action();
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    busy.value = false;
  }
}
function publish() {
  return run(async () => {
    const { reserveForLevels, ...terms } = form.value;
    const body = { ...couponRequest(terms), ...(reserveForLevels ? { reserveForLevels } : {}) };
    sessionStorage.setItem(draftKey, JSON.stringify(body));
    pending.value = true;
    try {
      const { data } = await api.post<ResponseBody<CouponCampaign>>(
        base,
        body,
        { signal },
      );
      notice.value = `已发布「${data.data.name}」。`;
    } catch (cause) {
      if (
        axios.isAxiosError(cause) &&
        [400, 403, 404, 409].includes(cause.response?.status || 0)
      ) {
        sessionStorage.removeItem(draftKey);
        pending.value = false;
        form.value.requestId = requestId();
      }
      throw cause;
    }
    sessionStorage.removeItem(draftKey);
    pending.value = false;
    form.value = blank();
    await read(false);
  });
}
function closeCampaign(campaign: CouponCampaign) {
  return run(async () => {
    const { data } = await api.post<ResponseBody<CouponCampaign>>(
      `${base}/${campaign.id}/close`,
      null,
      { signal },
    );
    rows.value = rows.value.map((row) =>
      row.id === campaign.id ? data.data : row,
    );
    notice.value = `已停止「${campaign.name}」，已领券仍可使用。`;
  });
}
function state(campaign: CouponCampaign) {
  if (campaign.closed) return "已停止";
  if (campaign.claimUntil <= Date.now()) return "领取已截止";
  if (campaign.benefitRevision > 0 && !campaign.minLevelRank) return "权益未开放";
  return campaign.remaining ? "可领取" : "已领完";
}
function configured(campaign: CouponCampaign) {
  rows.value = rows.value.map((row) => row.id === campaign.id ? campaign : row);
  editing.value = null;
  notice.value = campaign.minLevelRank ? `已保存「${campaign.name}」的最低等级。` : `已撤回「${campaign.name}」的权益，已领券保留。`;
}
function refreshCampaigns() {
  editing.value = null;
  return run(() => read(false));
}
onMounted(() => run(() => read(false)));
onBeforeUnmount(() => controller.abort());
</script>

<template>
  <el-form label-position="top" @submit.prevent="publish">
    <p>每人限领一张；活动仅在站点公开营业时对车主可见。</p>
    <fieldset :disabled="busy || pending">
      <el-form-item label="券名称"
        ><el-input v-model.trim="form.name" required maxlength="64"
      /></el-form-item>
      <div class="grid">
        <CouponBenefitFields
          v-model:coupon-type="form.couponType"
          v-model:amount="form.amount"
          v-model:pay-percent="form.payPercent"
          :disabled="busy || pending"
        />
        <el-form-item label="最低消费（元）"
          ><el-input
            v-model="form.minimumAmount"
            type="number"
            required
            min="0"
            max="99999999.99"
            step="0.01"
        /></el-form-item>
        <el-form-item label="发放张数"
          ><el-input
            v-model="form.quantity"
            type="number"
            required
            min="1"
            max="100000"
            step="1"
        /></el-form-item>
        <el-form-item label="开放领取天数"
          ><el-input
            v-model="form.claimDays"
            type="number"
            required
            min="1"
            max="365"
            step="1"
        /></el-form-item>
        <el-form-item label="领取后有效天数"
          ><el-input
            v-model="form.validDays"
            type="number"
            required
            min="1"
            max="3650"
            step="1"
        /></el-form-item>
      </div>
      <label><input v-model="form.reserveForLevels" type="checkbox" /> 预留为等级专属活动（配置最低等级后才能领取）</label>
    </fieldset>
    <p v-if="pending && !busy">
      发布结果尚未确认，请按原内容重试，不会重复发布。
    </p>
    <el-button native-type="submit" type="primary" :disabled="busy">{{
      pending ? "重试发布" : "发布活动"
    }}</el-button>
  </el-form>
  <p v-if="error" role="alert" class="error">{{ error }}</p>
  <p v-if="notice" role="status" class="notice">{{ notice }}</p>
  <div class="heading">
    <h3>已发布活动</h3>
    <el-button :disabled="busy" @click="refreshCampaigns"
      >刷新活动</el-button
    >
  </div>
  <p v-if="!rows.length && !error">
    {{ busy ? "正在读取活动…" : "本站尚未发布领券活动。" }}
  </p>
  <article v-for="campaign in rows" :key="campaign.id" class="row">
    <div>
      <strong>{{ campaign.name }} · {{ state(campaign) }}</strong>
      <p>
        {{ couponLabel(campaign) }} ·
        {{ couponThreshold(campaign.minimumAmount) }} · 领取后
        {{ campaign.validDays }} 天有效
      </p>
      <p>
        剩余 {{ campaign.remaining }} / {{ campaign.quantity }} 张 ·
        {{ new Date(campaign.claimUntil).toLocaleString("zh-CN") }} 截止
      </p>
      <p>{{ campaign.benefitRevision ? (campaign.minLevelRank ? `等级专属 · 最低第 ${campaign.minLevelRank} 级` : '等级专属 · 未开放') : '普通活动' }}</p>
      <el-button :disabled="busy" @click="editing = editing === campaign.id ? null : campaign.id">{{ editing === campaign.id ? '收起设置' : '设置等级权益' }}</el-button>
      <LevelBenefitEditor v-if="editing === campaign.id" :key="`${campaign.id}:${campaign.benefitRevision}`" :campaign="campaign" :tenant-id="tenantId" :station-id="stationId" @saved="configured" @refresh="refreshCampaigns" />
    </div>
    <el-popconfirm
      v-if="!campaign.closed && campaign.remaining > 0 && campaign.claimUntil > Date.now()"
      title="停止新领取？已领券不受影响。"
      confirm-button-text="确认停止"
      cancel-button-text="取消"
      @confirm="closeCampaign(campaign)"
    >
      <template #reference
        ><el-button :disabled="busy">停止领取</el-button></template
      >
    </el-popconfirm>
  </article>
  <el-button v-if="cursor" :disabled="busy" @click="run(() => read(true))"
    >更多活动</el-button
  >
</template>
<style scoped>
fieldset {
  border: 0;
  padding: 0;
  margin: 0;
  min-width: 0;
}
</style>
