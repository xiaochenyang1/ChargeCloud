<script setup lang="ts">
import { Button as VanButton } from "vant";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { ownerHeaders } from "./orders";
const props = defineProps<{ orderNo: string; amount: number }>();
const emit = defineEmits<{ (e: "paid" | "unauthorized"): void }>();
const route = useRoute(),
  router = useRouter();
const busy = ref(false),
  message = ref(""),
  error = ref("");
const controller = new AbortController();
const labels = {
  NOT_STARTED: "尚未发起付款。",
  PENDING: "正在等待支付宝确认付款。",
  CLOSED: "本次交易已关闭，可以重新付款。",
  PAID: "付款已确认。",
};
async function act(checkout: boolean) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  message.value = "";
  try {
    const { data } = await api.post<
      ResponseBody<{ state: keyof typeof labels; checkoutUrl: string | null }>
    >(
      `/owners/orders/${encodeURIComponent(props.orderNo)}/payment${checkout ? "" : "/query"}`,
      null,
      { headers: ownerHeaders(), signal: controller.signal },
    );
    if (controller.signal.aborted) return;
    if (checkout && data.data.checkoutUrl) {
      window.location.assign(data.data.checkoutUrl);
      return;
    }
    message.value = labels[data.data.state];
    if (data.data.state === "PAID") emit("paid");
  } catch (e) {
    if (controller.signal.aborted) return;
    if (axios.isAxiosError(e) && e.response?.status === 401)
      emit("unauthorized");
    else error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
onMounted(() => {
  if (route.query.paymentReturn === "1") {
    void router.replace({ path: route.path });
    void act(false);
  }
});
onBeforeUnmount(() => controller.abort());
</script>
<template>
  <div class="payment" aria-label="账单付款">
    <van-button type="primary" :disabled="busy" @click="act(true)">
      支付宝沙箱付款 ¥ {{ amount.toFixed(2) }}
    </van-button>
    <van-button :disabled="busy" @click="act(false)">查询支付结果</van-button>
    <p v-if="busy || message" role="status">
      {{ busy ? "正在联系支付服务…" : message }}
    </p>
    <p v-if="error" role="alert">{{ error }}</p>
  </div>
</template>
<style scoped>
.payment {
  margin: 16px 0;
}
.payment .van-button {
  margin: 0 8px 8px 0;
}
</style>
