<script setup lang="ts">
import type { MemberSpending } from "../../shared/wallet";

defineProps<{ stats: MemberSpending }>();
</script>

<template>
  <dl>
    <div><dt>充电实付</dt><dd>¥{{ stats.chargingPaid }}（{{ stats.chargingCount }} 笔）</dd></div>
    <div><dt>会员购买实付</dt><dd>¥{{ stats.membershipPaid }}（{{ stats.membershipCount }} 笔）</dd></div>
    <div><dt>成功退款</dt><dd>¥{{ stats.summary.refunded }}（{{ stats.refundCount }} 笔）</dd></div>
    <div><dt>实付合计</dt><dd>¥{{ stats.summary.paid }}</dd></div>
    <div><dt>优惠抵扣</dt><dd>¥{{ stats.summary.discounted }}</dd></div>
    <div><dt>净支出</dt><dd><strong>¥{{ stats.summary.netPaid }}</strong></dd></div>
  </dl>
  <p>净支出为实付合计减去成功退款；未付订单不计实付，优惠不再扣减。</p>
</template>

<style scoped>
p { margin: 0; }
dl { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 9rem), 1fr)); gap: 12px; }
dd { margin: 4px 0 0; font-variant-numeric: tabular-nums; }
</style>
