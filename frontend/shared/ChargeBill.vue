<script setup lang="ts">
import { ref } from "vue";
import { useBillingControls } from "./billingControls";
import type { BillDetail } from "./billing";
import { bandLabels } from "./pricing";
defineProps<{ detail: BillDetail }>();
const { Collapse, CollapseItem } = useBillingControls();
const expanded = ref<string[]>([]);
const when = (time: number) =>
  new Date(time).toLocaleString("zh-CN", {
    hour12: false,
    timeZone: "Asia/Shanghai",
  });
</script>
<template>
  <section class="charge-bill" aria-label="充电账单">
    <h3>充电账单</h3>
    <template v-if="detail.bill">
      <p class="total">
        应付金额
        <strong>¥{{ detail.bill.payable.toFixed(2) }}</strong>
      </p>
      <dl>
        <dt>结算电量</dt>
        <dd>{{ detail.bill.energyKwh.toFixed(3) }} kWh</dd>
        <dt>电费</dt>
        <dd>¥{{ detail.bill.electricityFee.toFixed(2) }}</dd>
        <dt>服务费</dt>
        <dd>¥{{ detail.bill.serviceFee.toFixed(2) }}</dd>
        <dt>停车费</dt>
        <dd>¥{{ detail.bill.parkingFee.toFixed(2) }}</dd>
        <dt>
          优惠抵扣
          <span v-if="detail.bill.couponName">
            · {{ detail.bill.couponName }}
          </span>
        </dt>
        <dd>¥{{ detail.bill.discountAmount.toFixed(2) }}</dd>
        <dt>账单号</dt>
        <dd>{{ detail.bill.billNo }}</dd>
        <template v-if="detail.bill.paymentNo">
          <dt>支付宝交易号</dt>
          <dd>{{ detail.bill.tradeNo }}</dd>
          <dt>商户支付单号</dt>
          <dd>{{ detail.bill.paymentNo }}</dd>
          <dt>入账时间</dt>
          <dd>{{ when(detail.bill.recordedAt!) }}</dd>
        </template>
      </dl>
      <Collapse v-model="expanded">
        <CollapseItem
          name="lines"
          :title="`分段计费明细（${detail.bill.lines.length} 段）`"
        >
          <article v-for="line in detail.bill.lines" :key="line.fromAt">
            <strong>{{ bandLabels[line.band] }}</strong>
            <p>{{ when(line.fromAt) }} 至 {{ when(line.untilAt) }}</p>
            <p>
              表底 {{ line.startKwh.toFixed(3) }} →
              {{ line.endKwh.toFixed(3) }} kWh
            </p>
            <p>
              电费 {{ line.electricityRate }} 元/度，计
              {{ line.electricityAmount }} 元
              <br />
              服务费 {{ line.serviceRate }} 元/度，计
              {{ line.serviceAmount }} 元
            </p>
          </article>
        </CollapseItem>
      </Collapse>
    </template>
    <p v-else role="status">
      {{ detail.order.issue || "正在核对设备读数和分时费率。" }}
    </p>
  </section>
</template>
<style scoped>
.charge-bill {
  border-top: 1px solid var(--line);
  padding-top: 14px;
}
.charge-bill h3 {
  margin: 0 0 12px;
}
.total {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}
.total strong {
  font-size: 1.5rem;
  color: var(--brand);
}
dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 8px 16px;
}
dd {
  text-align: right;
  margin: 0;
  overflow-wrap: anywhere;
}
article {
  border-top: 1px solid var(--line);
  margin-top: 10px;
  padding-top: 10px;
}
article p {
  margin: 4px 0;
}
</style>
