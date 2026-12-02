<script setup lang="ts">
import { computed } from "vue";
import { useCascaderAreaData } from "@vant/area-data";

const props = defineProps<{ modelValue: string; disabled: boolean }>();
const emit = defineEmits<{ "update:modelValue": [value: string] }>();
const provinces = useCascaderAreaData();
type Region = (typeof provinces)[number];
const selected = computed<{ province?: Region; city?: Region; district?: Region }>(() => {
  const code = props.modelValue;
  if (!code) return {};
  for (const province of provinces) {
    if (province.value === code) return { province };
    for (const city of province.children ?? []) {
      if (city.value === code) return { province, city };
      const district = city.children?.find(region => region.value === code);
      if (district) return { province, city, district };
    }
  }
  return {};
});

function select(event: Event, parent = "") {
  emit("update:modelValue", (event.target as HTMLSelectElement).value || parent);
}
</script>

<template>
  <fieldset class="region-fields" :disabled="disabled">
    <legend>地区（可选）</legend>
    <label>
      省级地区
      <select name="province" :value="selected.province?.value ?? ''" @change="select($event)">
        <option value="">全部地区</option>
        <option v-for="province in provinces" :key="province.value" :value="province.value">{{ province.text }}</option>
      </select>
    </label>
    <label>
      市级地区
      <select name="city" :disabled="!selected.province" :value="selected.city?.value ?? ''" @change="select($event, selected.province?.value)">
        <option value="">不限市级</option>
        <option v-for="city in selected.province?.children" :key="city.value" :value="city.value">{{ city.text }}</option>
      </select>
    </label>
    <label>
      区县
      <select name="district" :disabled="!selected.city" :value="selected.district?.value ?? ''" @change="select($event, selected.city?.value)">
        <option value="">不限区县</option>
        <option v-for="district in selected.city?.children" :key="district.value" :value="district.value">{{ district.text }}</option>
      </select>
    </label>
  </fieldset>
</template>

<style scoped>
.region-fields {
  flex: 1 0 100%;
  display: flex;
  flex-wrap: wrap;
  min-width: 0;
  gap: 8px;
  margin: 0;
  padding: 0;
  border: 0;
}
.region-fields legend {
  margin-bottom: 4px;
  padding: 0;
}
</style>
