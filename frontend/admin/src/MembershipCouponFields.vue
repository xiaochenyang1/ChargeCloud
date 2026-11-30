<script setup lang="ts">
import { ElButton, ElCheckbox, ElFormItem, ElInput } from "element-plus";
import { onBeforeUnmount, ref, watch } from "vue";
import {
  api,
  errorText,
  type AdminStation,
  type Page,
  type ResponseBody,
} from "../../shared/api";
import {
  giftDraft,
  type GiftCouponDraft,
  type GiftCoupon,
} from "../../shared/membership";
import CouponBenefitFields from "./CouponBenefitFields.vue";

const props = defineProps<{
  tenantId: string;
  disabled: boolean;
  original?: GiftCoupon | null;
}>();
const draft = defineModel<GiftCouponDraft | null>({ required: true });
const stations = ref<AdminStation[]>([]),
  cursor = ref<string | null>(null),
  busy = ref(false),
  problem = ref("");
let request: AbortController | undefined;
async function load(more = false) {
  request?.abort();
  const { signal } = (request = new AbortController());
  busy.value = true;
  problem.value = "";
  try {
    const { data } = await api.get<ResponseBody<Page<AdminStation>>>(
      "/admin/stations",
      {
        params: {
          tenantId: props.tenantId,
          publicOnly: true,
          afterId: more ? cursor.value : undefined,
          size: 50,
        },
        signal,
      },
    );
    if (signal.aborted) return;
    stations.value = more
      ? stations.value.concat(data.data.items)
      : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (cause) {
    if (!signal.aborted) problem.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
watch(
  [() => !!draft.value, () => props.tenantId],
  ([enabled]) => {
    request?.abort();
    stations.value = [];
    cursor.value = null;
    problem.value = "";
    busy.value = false;
    if (enabled) void load();
  },
  { immediate: true },
);
onBeforeUnmount(() => request?.abort());
</script>
<template>
  <fieldset>
    <legend>每次开通或续费赠券</legend>
    <el-checkbox
      :model-value="!!draft"
      :disabled="disabled"
      @change="(enabled) => (draft = enabled ? giftDraft(original) : null)"
      >付款确认后赠送一张站点券</el-checkbox
    >
    <template v-if="draft">
      <el-form-item label="适用站点">
        <select
          v-model="draft.stationId"
          aria-label="适用站点"
          required
          :disabled="disabled"
        >
          <option value="" disabled>请选择本站券适用的站点</option>
          <option
            v-if="
              original &&
              !stations.some((station) => station.id === original?.stationId)
            "
            :value="original.stationId"
          >
            {{ original.stationName }}（原配置）
          </option>
          <option
            v-for="station in stations"
            :key="station.id"
            :value="station.id"
          >
            {{ station.name }}
          </option>
        </select>
        <el-button
          v-if="cursor || problem"
          native-type="button"
          :disabled="busy || disabled"
          @click="load(!!cursor)"
          >{{ problem ? "重试读取站点" : "更多站点" }}</el-button
        >
        <span v-if="problem" role="alert">{{ problem }}</span>
        <small v-else>{{
          busy
            ? "正在读取站点…"
            : "仅可选择本运营商已发布且营业的站点。站点撤回后暂停销售该套餐，原购买单仍按原约定发券。"
        }}</small>
      </el-form-item>
      <el-form-item label="赠券名称"
        ><el-input
          v-model.trim="draft.name"
          maxlength="64"
          required
          :disabled="disabled"
      /></el-form-item>
      <CouponBenefitFields
        v-model:coupon-type="draft.couponType"
        v-model:amount="draft.amount"
        v-model:pay-percent="draft.payPercent"
        :disabled="disabled"
      />
      <el-form-item label="最低消费（元）"
        ><el-input
          v-model="draft.minimumAmount"
          type="number"
          min="0"
          max="99999999.99"
          step="0.01"
          required
          :disabled="disabled"
      /></el-form-item>
      <el-form-item label="发券后有效天数"
        ><el-input
          v-model="draft.validDays"
          type="number"
          min="1"
          max="3650"
          step="1"
          required
          :disabled="disabled"
      /></el-form-item>
    </template>
  </fieldset>
</template>
<style scoped>
fieldset {
  min-width: 0;
  margin: 1rem 0;
  padding: 1rem;
  border: 1px solid var(--line);
  border-radius: 8px;
}
select {
  width: 100%;
  max-width: 100%;
  padding: 0.5rem;
}
</style>
