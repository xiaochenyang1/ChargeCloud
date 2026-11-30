<script setup lang="ts">
import { ElButton } from "element-plus";
import { onBeforeUnmount, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { giftCouponLabel, type MemberPurchase } from "../../shared/membership";
const props = defineProps<{ tenantId: string; purchaseNo: string }>();
const purchase = ref<MemberPurchase | null>(null),
  error = ref(""),
  busy = ref(false);
const controller = new AbortController();
const states = {
  CREATED: "待付款",
  PENDING: "等待支付宝确认",
  PAID: "已付款",
  CLOSED: "已关闭",
};
async function toggle() {
  if (purchase.value) {
    purchase.value = null;
    return;
  }
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<MemberPurchase>>(
      `/admin/operators/${props.tenantId}/financial-reports/membership-purchases/${encodeURIComponent(props.purchaseNo)}`,
      { signal: controller.signal },
    );
    if (!controller.signal.aborted) purchase.value = data.data;
  } catch (e) {
    if (!controller.signal.aborted) error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
onBeforeUnmount(() => controller.abort());
</script>
<template>
  <el-button
    native-type="button"
    :disabled="busy"
    :aria-expanded="!!purchase"
    @click="toggle"
  >
    {{ purchase ? "收起会员购买单" : "查看会员购买单" }}
  </el-button>
  <p v-if="error" class="error" role="alert">{{ error }}</p>
  <section v-if="purchase" aria-label="会员购买单快照" class="purchase">
    <strong>{{ purchase.planName }} · {{ states[purchase.state] }}</strong>
    <p>{{ purchase.operatorName }} · 套餐版本 {{ purchase.planRevision }}</p>
    <p>订单金额 ¥{{ purchase.price }} / {{ purchase.durationDays }} 天</p>
    <p>购买单号 {{ purchase.purchaseNo }}</p>
    <p v-if="purchase.tradeNo">支付宝交易号 {{ purchase.tradeNo }}</p>
    <p>购买时的权益：{{ purchase.benefits }}</p>
    <p>购买时约定的赠分：{{ purchase.giftPoints }} 分</p>
    <p>
      购买时约定的赠券：{{
        purchase.giftCoupon ? giftCouponLabel(purchase.giftCoupon) : "无"
      }}
    </p>
  </section>
</template>
<style scoped>
.purchase {
  white-space: normal;
  overflow-wrap: anywhere;
  min-width: 15rem;
  max-width: 26rem;
  margin-top: 0.6rem;
}
.purchase p {
  margin: 0.35rem 0;
}
</style>
