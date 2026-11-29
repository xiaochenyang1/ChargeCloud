<script setup lang="ts">
import { Button as VanButton } from "vant";
import { ref, watch } from "vue";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import OrderRefunds from "../../shared/OrderRefunds.vue";
import OwnerPayment from "./OwnerPayment.vue";
import ChargeBill from "../../shared/ChargeBill.vue";
import type { BillDetail } from "../../shared/billing";
import { ownerHeaders } from "./orders";
const props = defineProps<{ orderNo: string; state: string }>();
const emit = defineEmits<{ (event: "unauthorized" | "paid"): void }>();
const detail = ref<BillDetail | null>(null),
  error = ref(""),
  retry = ref(0);
watch(
  [() => props.orderNo, () => props.state, retry],
  ([order], _, cleanup) => {
    const controller = new AbortController();
    let timer = 0;
    cleanup(() => {
      controller.abort();
      clearTimeout(timer);
    });
    detail.value = null;
    error.value = "";
    async function load() {
      try {
        const { data } = await api.get<ResponseBody<BillDetail>>(
          `/owners/orders/${order}/bill`,
          { headers: ownerHeaders(), signal: controller.signal },
        );
        if (controller.signal.aborted) return;
        detail.value = data.data;
        error.value = "";
        if (!data.data.bill) timer = window.setTimeout(load, 10000);
      } catch (e) {
        if (controller.signal.aborted) return;
        if (axios.isAxiosError(e) && e.response?.status === 401)
          emit("unauthorized");
        else error.value = errorText(e);
      }
    }
    void load();
  },
  { immediate: true },
);
</script>
<template>
  <ChargeBill v-if="detail" :detail="detail" />
  <OrderRefunds
    v-if="detail?.bill?.paymentNo"
    :key="orderNo"
    :order-no="orderNo"
    :auth-headers="ownerHeaders"
    @unauthorized="emit('unauthorized')"
  />
  <OwnerPayment
    v-if="detail?.bill && detail.order.state === 'PENDING_PAYMENT'"
    :key="orderNo"
    :order-no="orderNo"
    :amount="detail.bill.payable"
    @unauthorized="emit('unauthorized')"
    @paid="emit('paid')"
  />
  <p v-if="error" role="alert">
    {{ error }}
    <van-button @click="retry++">重新查询账单</van-button>
  </p>
</template>
