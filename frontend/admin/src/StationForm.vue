<script setup lang="ts">
import { reactive, ref } from "vue";
import {
  api,
  errorText,
  type AdminStation,
  type Operator,
} from "../../shared/api";
const props = defineProps<{
  station: AdminStation | null;
  operators: Operator[];
}>();
const emit = defineEmits<{ saved: [] }>();
const source = props.station;
const tenant = ref(source?.tenantId || props.operators[0]?.id || "");
const form = reactive({
  stationCode: source?.stationCode || "",
  name: source?.name || "",
  city: source?.city || "",
  address: source?.address || "",
  longitude: String(source?.longitude ?? ""),
  latitude: String(source?.latitude ?? ""),
  openingHours: source?.openingHours || "",
  contactPhone: source?.contactPhone || "",
  operatingStatus: source?.operatingStatus || "OPEN",
});
const busy = ref(false),
  error = ref("");
async function save() {
  error.value = "";
  if (Boolean(form.longitude) !== Boolean(form.latitude)) {
    error.value = "经度和纬度需一起填写。";
    return;
  }
  busy.value = true;
  try {
    const { stationCode, ...details } = form;
    const body = {
      ...details,
      longitude: form.longitude === "" ? null : Number(form.longitude),
      latitude: form.latitude === "" ? null : Number(form.latitude),
      contactPhone: form.contactPhone || null,
      openingHours: form.openingHours || null,
    };
    if (source) await api.put(`/admin/stations/${source.id}`, body);
    else
      await api.post(`/admin/operators/${tenant.value}/stations`, {
        ...body,
        stationCode,
      });
    emit("saved");
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <form @submit.prevent="save">
    <div class="grid">
      <label
        >所属运营商<select v-model="tenant" :disabled="!!station" required>
          <option v-for="t in operators" :key="t.id" :value="t.id">
            {{ t.name }}
          </option>
        </select></label
      ><label
        >站点编号<input
          required
          maxlength="64"
          pattern="[A-Za-z0-9_\-]+"
          :disabled="!!station"
          v-model.trim="form.stationCode" /></label
      ><label
        >站点名称<input
          required
          maxlength="128"
          v-model.trim="form.name" /></label
      ><label
        >所在城市<input required maxlength="64" v-model.trim="form.city"
      /></label>
    </div>
    <label
      >详细地址<input required maxlength="255" v-model.trim="form.address"
    /></label>
    <div class="grid">
      <label
        >经度<input
          type="number"
          step="0.000001"
          min="-180"
          max="180"
          :value="form.longitude"
          @input="
            form.longitude = ($event.target as HTMLInputElement).value
          " /></label
      ><label
        >纬度<input
          type="number"
          step="0.000001"
          min="-90"
          max="90"
          :value="form.latitude"
          @input="
            form.latitude = ($event.target as HTMLInputElement).value
          " /></label
      ><label
        >营业时间<input
          maxlength="128"
          v-model.trim="form.openingHours"
          placeholder="如 06:00–22:00" /></label
      ><label
        >联系电话<input
          maxlength="32"
          type="tel"
          v-model.trim="form.contactPhone"
      /></label>
    </div>
    <label
      >营业状态<select v-model="form.operatingStatus">
        <option value="OPEN">营业</option>
        <option value="CLOSED">暂停营业</option>
      </select></label
    >
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <button class="primary" :disabled="busy">
      {{ station ? "保存修改" : "保存草稿" }}
    </button>
  </form>
</template>
