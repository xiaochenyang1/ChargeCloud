<script setup lang="ts">
import {
  ElButton,
  ElForm,
  ElFormItem,
  ElInput,
  ElOption,
  ElSelect,
} from "element-plus";
import { reactive, ref } from "vue";
import StationRegionSelect from "./StationRegionSelect.vue";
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
const regionRequired = ref(false);
async function save() {
  if (busy.value) return;
  error.value = "";
  regionRequired.value = true;
  if (!form.city) return;
  if (!source && !tenant.value) {
    error.value = "请选择所属运营商。";
    return;
  }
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
  <el-form label-position="top" @submit.prevent="save">
    <div class="grid">
      <el-form-item label-position="top" label="所属运营商">
        <el-select v-model="tenant" :disabled="!!station">
          <el-option
            v-for="t in operators"
            :key="t.id"
            :value="t.id"
            :label="t.name"
          />
        </el-select>
      </el-form-item>
      <el-form-item label-position="top" label="站点编号">
        <el-input
          required
          maxlength="64"
          pattern="[A-Za-z0-9_\-]+"
          :disabled="!!station"
          v-model.trim="form.stationCode"
        />
      </el-form-item>
    </div>
    <el-form-item label-position="top" label="站点名称">
      <el-input required maxlength="128" v-model.trim="form.name" />
    </el-form-item>
    <el-form-item
      label-position="top"
      label="所在城市"
      required
      :error="regionRequired && !form.city ? '请选择完整的省、市和区县。' : ''"
    >
      <StationRegionSelect v-model="form.city" />
    </el-form-item>
    <el-form-item label-position="top" label="详细地址">
      <el-input required maxlength="255" v-model.trim="form.address" />
    </el-form-item>
    <div class="grid">
      <el-form-item label-position="top" label="经度（WGS84）">
        <el-input
          type="number"
          step="0.000001"
          min="-180"
          max="180"
          v-model="form.longitude"
        />
      </el-form-item>
      <el-form-item label-position="top" label="纬度（WGS84）">
        <el-input
          type="number"
          step="0.000001"
          min="-90"
          max="90"
          v-model="form.latitude"
        />
      </el-form-item>
      <el-form-item label-position="top" label="营业时间">
        <el-input
          maxlength="128"
          v-model.trim="form.openingHours"
          placeholder="如 06:00–22:00"
        />
      </el-form-item>
      <el-form-item label-position="top" label="联系电话">
        <el-input maxlength="32" type="tel" v-model.trim="form.contactPhone" />
      </el-form-item>
    </div>
    <el-form-item label-position="top" label="营业状态">
      <el-select v-model="form.operatingStatus">
        <el-option value="OPEN" label="营业" />
        <el-option value="CLOSED" label="暂停营业" />
      </el-select>
    </el-form-item>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <el-button type="primary" :disabled="busy" native-type="submit">
      {{ station ? "保存修改" : "保存草稿" }}
    </el-button>
  </el-form>
</template>
