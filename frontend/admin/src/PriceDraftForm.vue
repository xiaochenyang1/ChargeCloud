<script setup lang="ts">
import { ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
import {
  bandLabels,
  type PriceDetail,
  type PricePeriod,
  type PriceVersion,
} from "../../shared/pricing";
const props = defineProps<{
  url: string;
  source: PriceDetail | null;
  editing: boolean;
}>();
const emit = defineEmits<{ saved: [id: string] }>();
type InputPeriod = Omit<PricePeriod, "electricityRate" | "serviceRate"> & {
  electricityRate: number | "";
  serviceRate: number | "";
};
const initial = props.source;
const name = ref(initial ? initial.version.name : "");
const blankPeriod = (): InputPeriod => ({
  specialDate: null,
  startTime: "00:00",
  band: "FLAT",
  electricityRate: "",
  serviceRate: "",
});
const periods = ref<InputPeriod[]>(
  initial ? initial.periods.map((p) => ({ ...p })) : [blankPeriod()],
);
const busy = ref(false),
  error = ref("");
async function save() {
  busy.value = true;
  error.value = "";
  try {
    const body = {
      name: name.value,
      periods: periods.value.map((p) => ({
        ...p,
        specialDate: p.specialDate || null,
      })),
    };
    const { data } =
      props.editing && initial
        ? await api.put<ResponseBody<PriceVersion>>(
            `${props.url}/${initial.version.id}`,
            body,
            { params: { revision: initial.version.revision } },
          )
        : await api.post<ResponseBody<PriceVersion>>(props.url, body);
    emit("saved", data.data.id);
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <form @submit.prevent="save">
    <label>规则名称<input required maxlength="80" v-model.trim="name" /></label>
    <p class="muted">
      每一天都从 00:00
      开始，每段费率持续至下一段或当日结束。节假日填写具体日期，常规日留空。
    </p>
    <fieldset v-for="(p, i) in periods" :key="i">
      <legend>时段 {{ i + 1 }}</legend>
      <div class="period-fields">
        <label>节假日日期<input type="date" v-model="p.specialDate" /></label>
        <label
          >起始时间<input type="time" required v-model="p.startTime"
        /></label>
        <label
          >时段类型<select v-model="p.band">
            <option
              v-for="(label, value) in bandLabels"
              :value="value"
              :key="value"
            >
              {{ label }}
            </option>
          </select></label
        >
        <label
          >电费（元/kWh）<input
            type="number"
            required
            min="0"
            step="0.0001"
            max="9999.9999"
            v-model.number="p.electricityRate"
        /></label>
        <label
          >服务费（元/kWh）<input
            type="number"
            required
            min="0"
            step="0.0001"
            max="9999.9999"
            v-model.number="p.serviceRate"
        /></label>
        <button
          type="button"
          @click="periods.splice(i, 1)"
          :disabled="busy || periods.length === 1"
        >
          移除时段
        </button>
      </div>
    </fieldset>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <div class="actions">
      <button
        type="button"
        :disabled="busy || periods.length >= 512"
        @click="periods.push(blankPeriod())"
      >
        添加时段
      </button>
      <button class="primary" :disabled="busy">保存草稿</button>
    </div>
  </form>
</template>
<style scoped>
fieldset {
  border: 1px solid var(--line);
  border-radius: 8px;
  margin: 0 0 12px;
}
.period-fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(145px, 1fr));
  gap: 10px;
  align-items: end;
}
.period-fields label {
  margin: 0;
}
</style>
