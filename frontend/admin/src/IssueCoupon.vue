<script setup lang="ts">
import {
  ElButton,
  ElCollapse,
  ElCollapseItem,
  ElForm,
  ElFormItem,
  ElInput,
} from "element-plus";
import axios from "axios";
import { ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { requestId } from "../../shared/requestId";
import {
  couponRequest,
  restoreCouponDraft,
  type BenefitDraft,
} from "../../shared/couponCampaigns";
import CouponBenefitFields from "./CouponBenefitFields.vue";
const props = defineProps<{ stationId: string; orderNo: string }>();
const key = `starcharge:coupon:${props.stationId}:${props.orderNo}`;
interface Draft extends BenefitDraft {
  name: string;
  minimumAmount: string;
  validDays: number;
  requestId: string;
}
const empty = (): Draft => ({
  name: "",
  couponType: "FIXED",
  payPercent: "80",
  amount: "",
  minimumAmount: "0",
  validDays: 30,
  requestId: requestId(),
});
const expanded = ref<string[]>([]);
const form = ref(restoreCouponDraft(key, empty())),
  pending = ref(!!sessionStorage.getItem(key)),
  working = ref(false),
  error = ref(""),
  issued = ref("");
async function submit() {
  if (working.value || issued.value) return;
  working.value = true;
  error.value = "";
  try {
    const body = couponRequest(form.value);
    sessionStorage.setItem(key, JSON.stringify(body));
    pending.value = true;
    const { data } = await api.post<ResponseBody<{ couponNo: string }>>(
      `/admin/stations/${props.stationId}/billing/${props.orderNo}/coupons`,
      body,
    );
    sessionStorage.removeItem(key);
    pending.value = false;
    issued.value = data.data.couponNo;
  } catch (e) {
    if (
      axios.isAxiosError(e) &&
      [400, 403, 404, 409, 422].includes(e.response?.status ?? 0)
    ) {
      sessionStorage.removeItem(key);
      pending.value = false;
      form.value.requestId = requestId();
    }
    error.value = errorText(e);
  } finally {
    working.value = false;
  }
}
function reset() {
  issued.value = "";
  form.value = empty();
}
</script>
<template>
  <el-collapse v-model="expanded">
    <el-collapse-item name="coupon" title="向本单车主发放充电券">
      <el-form label-position="top" v-if="!issued" @submit.prevent="submit">
        <el-form-item label-position="top" label="优惠券名称">
          <el-input
            v-model.trim="form.name"
            :disabled="working || pending"
            required
            maxlength="64"
          />
        </el-form-item>
        <CouponBenefitFields
          v-model:coupon-type="form.couponType"
          v-model:amount="form.amount"
          v-model:pay-percent="form.payPercent"
          :disabled="working || pending"
        />
        <el-form-item label-position="top" label="最低消费（元）">
          <el-input
            v-model="form.minimumAmount"
            type="number"
            :disabled="working || pending"
            required
            min="0"
            max="99999999.99"
            step="0.01"
          />
        </el-form-item>
        <el-form-item label-position="top" label="有效天数">
          <el-input
            v-model.number="form.validDays"
            type="number"
            :disabled="working || pending"
            required
            min="1"
            max="3650"
            step="1"
          />
        </el-form-item>
        <p>本券限本站使用，符合门槛的订单在结算时自动抵扣。</p>
        <el-button :disabled="working" type="primary" native-type="submit">
          {{ working ? "正在发放…" : pending ? "重试上次发券" : "确认发券" }}
        </el-button>
      </el-form>
      <div v-else role="status">
        <p>已发放「{{ form.name }}」</p>
        <el-button @click="reset">再发一张</el-button>
      </div>
      <p v-if="error" role="alert">{{ error }}</p>
    </el-collapse-item>
  </el-collapse>
</template>
<style scoped>
form {
  gap: 12px;
  margin-top: 14px;
}
</style>
