<script setup lang="ts">
import { ElFormItem, ElInput, ElRadioButton, ElRadioGroup } from "element-plus";
import type { CouponType } from "../../shared/couponCampaigns";
defineProps<{ disabled: boolean }>();
const couponType = defineModel<CouponType>("couponType", { required: true });
const amount = defineModel<string>("amount", { required: true });
const payPercent = defineModel<string>("payPercent", { required: true });
</script>
<template>
  <el-form-item label="券类型">
    <el-radio-group
      v-model="couponType"
      :disabled="disabled"
      aria-label="券类型"
    >
      <el-radio-button value="FIXED">满减券</el-radio-button>
      <el-radio-button value="DISCOUNT">折扣券</el-radio-button>
    </el-radio-group>
  </el-form-item>
  <el-form-item v-if="couponType === 'DISCOUNT'" label="支付比例（%）">
    <el-input
      v-model="payPercent"
      :disabled="disabled"
      type="number"
      required
      min="1"
      max="99"
      step="1"
      placeholder="80 表示八折，85 表示八五折"
    />
    <small>填 1–99 的整数。80 表示车主支付原价的 80%，不是减免 80%。</small>
  </el-form-item>
  <el-form-item v-else label="面额（元）">
    <el-input
      v-model="amount"
      :disabled="disabled"
      type="number"
      required
      min="0.01"
      max="99999999.99"
      step="0.01"
    />
  </el-form-item>
</template>
