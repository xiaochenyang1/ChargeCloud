<script setup lang="ts">
import { bandLabels, type CurrentPrice } from "../../shared/pricing";
defineProps<{ price: CurrentPrice | null }>();
</script>
<template>
  <div v-if="price" class="quote">
    <p class="muted">
      {{ bandLabels[price.band] }} · V{{ price.versionNo }} ·
      {{ price.quotedAt.replace("T", " ") }}（北京时间）
    </p>
    <dl>
      <dt>电费</dt>
      <dd>{{ price.electricityRate }} 元/kWh</dd>
      <dt>服务费</dt>
      <dd>{{ price.serviceRate }} 元/kWh</dd>
    </dl>
  </div>
  <p v-else>本站暂无生效费率。</p>
</template>
<style scoped>
.quote dl {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 8px;
}
.quote dd {
  text-align: right;
  margin: 0;
}
.quote dt {
  color: #55716a;
}
</style>
