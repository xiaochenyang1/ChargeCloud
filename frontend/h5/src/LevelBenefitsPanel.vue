<script setup lang="ts">
import axios from "axios";
import { Button as VanButton } from "vant";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import { couponLabel, couponThreshold, type CouponPage, type LevelOffer } from "../../shared/couponCampaigns";
import { ownerHeaders } from "./orders";

const props = defineProps<{ tenantId: string }>();
const emit = defineEmits<{ expired: [] }>();
const rows = ref<LevelOffer[]>([]), cursor = ref<string | null>(null);
const busy = ref(false), notice = ref(""), error = ref("");
const controller = new AbortController();
const { signal } = controller;
const states = { AVAILABLE: "可领取", LEVEL_REQUIRED: "等级不足", SOLD_OUT: "已领完", CLAIMED: "已领取" };
function options() { return { headers: ownerHeaders(), signal }; }
async function read(more: boolean) {
  const { data } = await api.get<ResponseBody<CouponPage<LevelOffer>>>(`/owners/operators/${props.tenantId}/level-benefits`, {
    ...options(), params: { beforeId: more ? cursor.value : undefined },
  });
  if (signal.aborted) return;
  rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
  cursor.value = data.data.nextBeforeId;
}
async function run(action: () => Promise<void>) {
  if (busy.value) return;
  busy.value = true;
  error.value = notice.value = "";
  try { await action(); }
  catch (cause) {
    if (signal.aborted) return;
    if (axios.isAxiosError(cause) && cause.response?.status === 401) emit("expired");
    else error.value = errorText(cause);
  } finally { if (!signal.aborted) busy.value = false; }
}
function claim(row: LevelOffer) {
  return run(async () => {
    try { await api.post(`/owners/coupon-campaigns/${row.id}/claim`, null, options()); }
    catch (cause) {
      if (!signal.aborted && axios.isAxiosError(cause) && [404, 409].includes(cause.response?.status ?? 0)) await read(false);
      throw cause;
    }
    if (signal.aborted) return;
    row.status = "CLAIMED";
    notice.value = `已领取「${row.name}」，可在我的券中查看。`;
    await read(false);
  });
}
onMounted(() => run(() => read(false)));
onBeforeUnmount(() => controller.abort());
</script>

<template>
  <section aria-label="我的等级领券权益">
    <h3>等级领券权益</h3>
    <p>每项活动限领一张，领取时以本运营商当前等级为准。</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="busy && !rows.length">正在读取权益…</p>
    <p v-else-if="!error && !rows.length">该运营商暂无开放的等级券。</p>
    <ul><li v-for="row in rows" :key="row.id">
      <strong>{{ row.name }}</strong> · {{ row.stationName }}<br />
      {{ couponLabel(row) }} · {{ couponThreshold(row.minimumAmount) }} · 领取后 {{ row.validDays }} 天有效<br />
      {{ row.minLevelName }}及以上 · 剩余 {{ row.remaining }} 张 · {{ states[row.status] }}
      <van-button v-if="row.status === 'AVAILABLE'" size="small" :disabled="busy" @click="claim(row)">领取等级券</van-button>
    </li></ul>
    <van-button v-if="cursor" size="small" :disabled="busy" @click="run(() => read(true))">更多权益</van-button>
    <van-button size="small" :disabled="busy" @click="run(() => read(false))">刷新权益</van-button>
    <router-link to="/coupons">查看我的券</router-link>
  </section>
</template>
<style scoped>
ul { list-style: none; padding: 0; }
li { padding: 10px 0; border-top: 1px solid var(--line); overflow-wrap: anywhere; }
a { margin-left: 8px; color: var(--brand); }
</style>
