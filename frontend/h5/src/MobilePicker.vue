<script setup lang="ts">
import { computed, ref } from "vue";
import {
  Button as VanButton,
  Icon as VanIcon,
  Picker as VanPicker,
  Popup as VanPopup,
} from "vant";

const props = defineProps<{
  label: string;
  value: string;
  options: { text: string; value: string }[];
  disabled?: boolean;
}>();
const emit = defineEmits<{ change: [value: string] }>();
const open = ref(false);
const trigger = ref<InstanceType<typeof VanButton>>();
const draft = ref<string[]>([]);
const selected = computed(() =>
  props.options.find((item) => item.value === props.value),
);

function show() {
  draft.value = [props.value];
  open.value = true;
}
function confirm({ selectedValues }: { selectedValues: (string | number)[] }) {
  open.value = false;
  if (selectedValues.length) emit("change", String(selectedValues[0]));
}
function restoreFocus() {
  trigger.value?.$el.focus({ preventScroll: true });
}
</script>
<template>
  <van-button
    ref="trigger"
    class="picker-trigger"
    :disabled="disabled"
    :aria-label="`${label}：${selected?.text || '请选择'}`"
    aria-haspopup="dialog"
    :aria-expanded="open"
    @click="show"
  >
    {{ selected?.text || "请选择" }}
    <van-icon name="arrow-down" aria-hidden="true" />
  </van-button>
  <van-popup
    v-model:show="open"
    position="bottom"
    round
    teleport="body"
    safe-area-inset-bottom
    close-on-popstate
    :aria-label="label"
    :tabindex="0"
    @keydown.esc="open = false"
    @closed="restoreFocus"
  >
    <van-picker
      v-model="draft"
      :title="label"
      :columns="options"
      :visible-option-num="5"
      @confirm="confirm"
      @cancel="open = false"
    />
  </van-popup>
</template>
<style scoped>
.picker-trigger {
  max-width: 100%;
  color: var(--brand);
}
.picker-trigger .van-icon {
  margin-left: 4px;
  font-size: 0.85em;
}
</style>
