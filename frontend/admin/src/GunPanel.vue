<script setup lang="ts">
import {
  ElButton,
  ElDialog,
  ElForm,
  ElFormItem,
  ElInput,
  ElOption,
  ElSelect,
} from "element-plus";
import { onMounted, reactive, ref } from "vue";
import QRCode from "qrcode";
import { api, errorText, type Page, type ResponseBody } from "../../shared/api";
import {
  appendEquipmentPage,
  gunLabel,
  gunType,
  type Device,
  type Gun,
} from "../../shared/equipment";
const props = defineProps<{ device: Device }>();
const base = `/admin/stations/${props.device.stationId}/devices/${props.device.id}/guns`;
const rows = ref<Gun[]>([]),
  cursor = ref<string | null>(null),
  error = ref(""),
  busy = ref(false);
const editing = ref<Gun | null>(null),
  editOpen = ref(false),
  saving = ref(false),
  formError = ref("");
const form = reactive({ gunNo: "", connectorType: "DC", maxPowerKw: "" });
const qrGun = ref<Gun | null>(null),
  qrOpen = ref(false),
  qrImage = ref(""),
  scanUrl = ref(""),
  qrError = ref("");
async function load(more = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<Page<Gun>>>(base, {
      params: { afterId: more ? cursor.value : "0" },
    });
    rows.value = more
      ? appendEquipmentPage(rows.value, data.data.items)
      : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
function open(gun: Gun | null) {
  editing.value = gun;
  formError.value = "";
  Object.assign(form, {
    gunNo: gun?.gunNo || "",
    connectorType: gun?.connectorType || "DC",
    maxPowerKw: String(gun?.maxPowerKw ?? ""),
  });
  editOpen.value = true;
}
async function save() {
  if (saving.value) return;
  saving.value = true;
  formError.value = "";
  try {
    const details = {
      connectorType: form.connectorType,
      maxPowerKw: Number(form.maxPowerKw),
    };
    const result = editing.value
      ? await api.put<ResponseBody<Gun>>(`${base}/${editing.value.id}`, details)
      : await api.post<ResponseBody<Gun>>(base, {
          ...details,
          gunNo: form.gunNo,
        });
    const saved = result.data.data;
    if (editing.value)
      rows.value = rows.value.map((g) => (g.id === saved.id ? saved : g));
    else {
      rows.value.unshift(saved);
    }
    editOpen.value = false;
  } catch (e) {
    formError.value = errorText(e);
  } finally {
    saving.value = false;
  }
}
async function showQr(gun: Gun) {
  qrGun.value = gun;
  qrImage.value = "";
  scanUrl.value = "";
  qrError.value = "";
  qrOpen.value = true;
  try {
    const baseUrl =
      import.meta.env.VITE_H5_BASE_URL ||
      (import.meta.env.DEV
        ? `${location.protocol}//${location.hostname}:5174/`
        : "");
    if (!baseUrl)
      throw new Error("请先配置车主端地址 VITE_H5_BASE_URL，再生成二维码。");
    const url = new URL(baseUrl);
    if (!["http:", "https:"].includes(url.protocol))
      throw new Error("车主端地址需要使用 HTTP 或 HTTPS。");
    url.hash = `/scan/${encodeURIComponent(gun.qrToken)}`;
    const png = await QRCode.toDataURL(url.href, {
      width: 360,
      margin: 4,
      errorCorrectionLevel: "M",
    });
    if (qrGun.value?.id === gun.id) {
      qrImage.value = png;
      scanUrl.value = url.href;
    }
  } catch (e) {
    qrError.value = e instanceof Error ? e.message : "生成二维码失败";
  }
}
onMounted(() => load());
</script>
<template>
  <div class="heading">
    <h3>充电枪</h3>
    <el-button @click="open(null)">登记充电枪</el-button>
  </div>
  <p v-if="error" class="error" role="alert">
    {{ error }}
    <el-button @click="load()">重试</el-button>
  </p>
  <p v-else-if="!rows.length" class="muted">
    {{ busy ? "正在查询…" : "该设备尚未登记充电枪。" }}
  </p>
  <article v-for="g in rows" :key="g.id" class="row">
    <div>
      <strong>{{ g.gunNo }} 号枪</strong>
      <p>
        {{ gunType(g.connectorType) }} · {{ g.maxPowerKw }} kW ·
        {{ gunLabel(g.gunStatus) }}
      </p>
      <p v-if="g.activeOrderState === 'STOPPING'">
        车主已请求停充，等待设备确认断电。
      </p>
      <p v-else-if="g.activeOrderState === 'VERIFYING'" class="error">
        订单待核实，枪位已保留。请核对设备的充电会话。
      </p>
    </div>
    <div class="actions">
      <el-button @click="open(g)">编辑充电枪</el-button>
      <el-button @click="showQr(g)">查看二维码</el-button>
    </div>
  </article>
  <el-button v-if="cursor" :disabled="busy" @click="load(true)">
    加载更多充电枪
  </el-button>
  <el-dialog
    v-model="editOpen"
    destroy-on-close
    :title="editing ? '编辑充电枪' : '登记充电枪'"
    width="460px"
  >
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item label-position="top" label="枪号">
        <el-input
          v-model.trim="form.gunNo"
          required
          maxlength="32"
          pattern="[A-Za-z0-9_\-]+"
          :disabled="!!editing"
        />
      </el-form-item>
      <el-form-item label-position="top" label="充电枪类型">
        <el-select v-model="form.connectorType">
          <el-option value="DC" label="直流快充" />
          <el-option value="AC" label="交流慢充" />
        </el-select>
      </el-form-item>
      <el-form-item label-position="top" label="最大功率（kW）">
        <el-input
          v-model="form.maxPowerKw"
          type="number"
          required
          min="0.01"
          max="99999.99"
          step="0.01"
        />
      </el-form-item>
      <p v-if="formError" class="error" role="alert">{{ formError }}</p>
      <el-button type="primary" :disabled="saving" native-type="submit">
        保存充电枪
      </el-button>
    </el-form>
  </el-dialog>
  <el-dialog v-model="qrOpen" title="充电枪二维码" width="400px">
    <div v-if="qrGun" class="qr">
      <strong>{{ device.deviceCode }} · {{ qrGun.gunNo }} 号枪</strong>
      <p v-if="qrError" role="alert" class="error">{{ qrError }}</p>
      <template v-else-if="qrImage">
        <img :src="qrImage" alt="充电枪二维码" />
        <div class="actions">
          <a
            class="action"
            :href="qrImage"
            :download="`${device.deviceCode}-${qrGun.gunNo}.png`"
          >
            下载二维码
          </a>
          <a :href="scanUrl" target="_blank" rel="noopener">打开车主页面</a>
        </div>
      </template>
      <p v-else>正在生成二维码…</p>
    </div>
  </el-dialog>
</template>
<style scoped>
h3,
.row p {
  margin: 0;
}
.row p {
  margin-top: 6px;
  color: #506960;
}
.qr {
  display: grid;
  justify-items: center;
  gap: 8px;
  text-align: center;
}
.qr img {
  max-width: 100%;
  width: 260px;
}
.qr a {
  color: var(--brand);
}
.qr .actions {
  justify-content: center;
}
</style>
