<script setup lang="ts">
import axios from "axios";
import { ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { requestId } from "../../shared/requestId";
const props = defineProps<{ stationId: string; orderNo: string }>();
const key = `starcharge:coupon:${props.stationId}:${props.orderNo}`;
interface Draft {
  name: string;
  amount: string;
  minimumAmount: string;
  validDays: number;
  requestId: string;
}
const empty = (): Draft => ({
  name: "",
  amount: "",
  minimumAmount: "0",
  validDays: 30,
  requestId: requestId(),
});
function restore() {
  try {
    const item = JSON.parse(
      sessionStorage.getItem(key) || "null",
    ) as Draft | null;
    if (item?.requestId) return item;
  } catch {}
  return empty();
}
const form = ref(restore()),
  pending = ref(!!sessionStorage.getItem(key)),
  working = ref(false),
  error = ref(""),
  issued = ref("");
async function submit() {
  if (working.value || issued.value) return;
  working.value = true;
  error.value = "";
  try {
    sessionStorage.setItem(key, JSON.stringify(form.value));
    pending.value = true;
    const { data } = await api.post<ResponseBody<{ couponNo: string }>>(
      `/admin/stations/${props.stationId}/billing/${props.orderNo}/coupons`,
      form.value,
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
  <details>
    <summary>向本单车主发放充电券</summary>
    <form v-if="!issued" @submit.prevent="submit">
      <label
        >优惠券名称<input
          v-model.trim="form.name"
          :disabled="working || pending"
          required
          maxlength="64" /></label
      ><label
        >面额（元）<input
          v-model="form.amount"
          type="number"
          :disabled="working || pending"
          required
          min="0.01"
          max="99999999.99"
          step="0.01" /></label
      ><label
        >最低消费（元）<input
          v-model="form.minimumAmount"
          type="number"
          :disabled="working || pending"
          required
          min="0"
          max="99999999.99"
          step="0.01" /></label
      ><label
        >有效天数<input
          v-model.number="form.validDays"
          type="number"
          :disabled="working || pending"
          required
          min="1"
          max="3650"
          step="1"
      /></label>
      <p>本券限本站使用，符合门槛的订单在结算时自动抵扣。</p>
      <button :disabled="working" class="primary">
        {{ working ? "正在发放…" : pending ? "重试上次发券" : "确认发券" }}
      </button>
    </form>
    <div v-else role="status">
      <p>已发放「{{ form.name }}」</p>
      <button @click="reset">再发一张</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
  </details>
</template>
<style scoped>
details {
  margin-top: 20px;
}
summary {
  cursor: pointer;
}
form,
label {
  display: grid;
  gap: 6px;
}
form {
  gap: 12px;
  margin-top: 14px;
}
</style>
