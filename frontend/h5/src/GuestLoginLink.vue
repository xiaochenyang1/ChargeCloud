<script setup lang="ts">
import { Icon as VanIcon } from "vant";
import type { RouteLocationRaw } from "vue-router";
defineProps<{ to: RouteLocationRaw; icon: string }>();
</script>
<template>
  <router-link class="guest-access" :to="to"
    ><van-icon :name="icon" aria-hidden="true" /><slot /><van-icon
      name="arrow"
      aria-hidden="true"
  /></router-link>
</template>
<style scoped>
.guest-access {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 20px;
  margin: 12px 0;
  background: white;
  border: 1px solid var(--line);
  border-radius: 16px;
  color: var(--brand);
  text-decoration: none;
  font-weight: 650;
}
.guest-access .van-icon:first-child {
  font-size: 25px;
}
.guest-access .van-icon:last-child {
  margin-left: auto;
}
</style>
