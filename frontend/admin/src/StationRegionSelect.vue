<script setup lang="ts">
import { computed, shallowRef } from "vue";
import { ElButton, ElOption, ElSelect } from "element-plus";
import {
  provinces,
  stationRegionLabel,
  stationRegionPath,
} from "./stationRegions";

const model = defineModel<string>({ required: true });
const original = model.value;
const initialPath = stationRegionPath(original);
const legacy = Boolean(original) && initialPath.length < 3;
const selection = shallowRef(initialPath);
const levels = computed(() => [
  { label: "省份", options: provinces },
  { label: "城市", options: selection.value[0]?.children ?? [] },
  { label: "区县", options: selection.value[1]?.children ?? [] },
]);

function select(level: number, code: string) {
  const option = levels.value[level].options.find(
    (item) => item.value === code,
  );
  if (!option || selection.value[level]?.value === code) return;
  selection.value = [...selection.value.slice(0, level), option];
  model.value = stationRegionLabel(selection.value);
}

function restore() {
  selection.value = initialPath;
  model.value = original;
}
</script>
<template>
  <div class="region-selects">
    <el-select
      v-for="(level, index) in levels"
      :key="level.label"
      :model-value="selection[index]?.value"
      :aria-label="level.label"
      :placeholder="`请选择${level.label}`"
      :disabled="!level.options.length"
      filterable
      @change="select(index, $event)"
    >
      <el-option
        v-for="option in level.options"
        :key="option.value"
        :value="option.value"
        :label="option.text"
      />
    </el-select>
  </div>
  <p v-if="legacy" class="legacy-city">
    原有城市为「{{ original }}」。
    <span v-if="model === original">可直接保存，或补全省市区。</span>
    <el-button v-else link type="primary" @click="restore">
      保留原城市
    </el-button>
  </p>
</template>
<style scoped>
.region-selects {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  width: 100%;
}
.legacy-city {
  color: var(--muted);
  margin: 6px 0 0;
  line-height: 1.5;
  font-size: 13px;
}
@media (max-width: 480px) {
  .region-selects {
    grid-template-columns: 1fr;
  }
}
</style>
