<script setup lang="ts">
import axios from "axios";
import { ElButton } from "element-plus";
import { onBeforeUnmount, onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import type { CouponCampaign } from "../../shared/couponCampaigns";
import type { LevelGuide } from "../../shared/membershipLevels";

const props = defineProps<{ stationId: string; tenantId: string; campaign: CouponCampaign }>();
const emit = defineEmits<{ saved: [campaign: CouponCampaign]; refresh: [] }>();
const guide = ref<LevelGuide>();
const selected = ref<number | null>(null), busy = ref(true), error = ref(""), stale = ref(false);
const controller = new AbortController();
const { signal } = controller;
onMounted(async () => {
  try {
    const { data } = await api.get<ResponseBody<LevelGuide>>(`/admin/operators/${props.tenantId}/membership-levels`, { signal });
    if (signal.aborted) return;
    guide.value = data.data;
    selected.value = guide.value.levels.find((level) => level.rank === props.campaign.minLevelRank)?.rank ?? null;
  } catch (cause) {
    if (!signal.aborted) error.value = errorText(cause);
  } finally {
    busy.value = false;
  }
});
async function save(rank: number) {
  if (busy.value || !guide.value || stale.value) return;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.put<ResponseBody<CouponCampaign>>(`/admin/stations/${props.stationId}/coupon-campaigns/${props.campaign.id}/level-benefit`,
      { expectedRevision: props.campaign.benefitRevision, guideRevision: guide.value.revision, minRank: rank }, { signal });
    if (!signal.aborted) emit("saved", data.data);
  } catch (cause) {
    if (signal.aborted) return;
    error.value = errorText(cause);
    stale.value = axios.isAxiosError(cause) && [404, 409].includes(cause.response?.status ?? 0);
  } finally {
    busy.value = false;
  }
}
onBeforeUnmount(() => controller.abort());
</script>

<template>
  <section aria-label="等级权益设置">
    <p>绑定后活动不再公开领取；门槛随本运营商最新等级说明更新。撤回不会收回已领券。</p>
    <p v-if="guide && !guide.levels.length">请先在「会员等级」发布等级说明。</p>
    <label v-if="guide?.levels.length">最低领取等级
      <select v-model="selected" :disabled="busy || stale">
        <option disabled :value="null">请选择等级</option>
        <option v-for="level in guide.levels" :key="level.rank" :value="level.rank">第 {{ level.rank }} 级 · {{ level.name }}（{{ level.minGrowth }} 成长值）</option>
      </select>
    </label>
    <el-button :disabled="busy || stale || selected === null" @click="selected !== null && save(selected)">保存等级权益</el-button>
    <el-button v-if="campaign.minLevelRank" :disabled="busy || stale || !guide" @click="save(0)">撤回权益</el-button>
    <p v-if="error" role="alert">{{ error }} <el-button :disabled="busy" @click="emit('refresh')">刷新活动后重试</el-button></p>
  </section>
</template>
