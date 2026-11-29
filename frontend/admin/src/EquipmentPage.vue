<script setup lang="ts">
import { onMounted, reactive, ref } from "vue";
import { ElDialog } from "element-plus";
import "element-plus/es/components/dialog/style/css";
import {
  api,
  errorText,
  type AdminStation,
  type Page,
  type Operator,
  type ResponseBody,
} from "../../shared/api";
import {
  appendEquipmentPage,
  connectionLabel,
  type Device,
} from "../../shared/equipment";
import GunPanel from "./GunPanel.vue";
const props = defineProps<{ stationId: string }>();
const station = ref<AdminStation | null>(null),
  devices = ref<Device[]>([]),
  selected = ref<Device | null>(null);
const endpoint = `/admin/stations/${encodeURIComponent(props.stationId)}`;
const cursor = ref<string | null>(null),
  busy = ref(false),
  error = ref("");
const canIssueKey = ref(false),
  keyDevice = ref<Device | null>(null),
  issuedKey = ref(""),
  keyError = ref(""),
  issuing = ref(false),
  refreshNumber = ref(0);
function showKeyDialog(device: Device) {
  issuedKey.value = "";
  keyError.value = "";
  keyDevice.value = device;
}
async function issueKey() {
  const device = keyDevice.value;
  if (!device || issuing.value) return;
  issuing.value = true;
  keyError.value = "";
  try {
    const { data } = await api.post<ResponseBody<{ key: string }>>(
      `${endpoint}/devices/${device.id}/heartbeat-key`,
    );
    issuedKey.value = data.data.key;
    await load();
  } catch (e) {
    keyError.value = errorText(e);
  } finally {
    issuing.value = false;
  }
}
const dialog = ref(false),
  editing = ref<Device | null>(null),
  saving = ref(false),
  formError = ref("");
const form = reactive({
  deviceCode: "",
  name: "",
  manufacturer: "",
  model: "",
});
async function load(more = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    if (!station.value) {
      const [info, access] = await Promise.all([
        api.get<ResponseBody<AdminStation>>(endpoint),
        api.get<ResponseBody<{ managedOperators: Operator[] }>>("/admin/me"),
      ]);
      station.value = info.data.data;
      canIssueKey.value = access.data.data.managedOperators.some(
        (t) => t.id === info.data.data.tenantId,
      );
    }
    if (!more) refreshNumber.value++;
    const { data } = await api.get<ResponseBody<Page<Device>>>(
      `${endpoint}/devices`,
      { params: { afterId: more ? cursor.value : "0" } },
    );
    devices.value = more
      ? appendEquipmentPage(devices.value, data.data.items)
      : data.data.items;
    cursor.value = data.data.nextAfterId;
    if (!more)
      selected.value =
        devices.value.find((d) => d.id === selected.value?.id) ||
        devices.value[0] ||
        null;
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
function open(device: Device | null) {
  editing.value = device;
  formError.value = "";
  Object.assign(form, {
    deviceCode: device?.deviceCode || "",
    name: device?.name || "",
    manufacturer: device?.manufacturer || "",
    model: device?.model || "",
  });
  dialog.value = true;
}
async function save() {
  if (saving.value) return;
  saving.value = true;
  formError.value = "";
  try {
    const details = {
      name: form.name,
      manufacturer: form.manufacturer || null,
      model: form.model || null,
    };
    const url = `${endpoint}/devices`;
    const response = editing.value
      ? await api.put<ResponseBody<Device>>(
          `${url}/${editing.value.id}`,
          details,
        )
      : await api.post<ResponseBody<Device>>(url, {
          ...details,
          deviceCode: form.deviceCode,
        });
    const device = response.data.data;
    if (editing.value)
      devices.value = devices.value.map((d) =>
        d.id === device.id ? device : d,
      );
    else devices.value.unshift(device);
    selected.value = device;
    dialog.value = false;
  } catch (e) {
    formError.value = errorText(e);
  } finally {
    saving.value = false;
  }
}
onMounted(() => load());
</script>
<template>
  <header class="top">
    <div class="brand">
      <span class="mark" aria-hidden="true">ϟ</span>星能充
      <small>运营管理</small>
    </div>
    <router-link class="back" to="/">返回站点管理</router-link>
  </header>
  <main class="workspace">
    <p v-if="station" class="muted">{{ station.name }} · {{ station.city }}</p>
    <div class="heading">
      <h1>设备与充电枪</h1>
      <div class="actions">
        <button :disabled="busy" @click="load()">刷新</button
        ><button v-if="station" class="primary" @click="open(null)">
          登记设备
        </button>
      </div>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <div class="equipment-layout">
      <section class="panel">
        <h2>充电设备</h2>
        <p v-if="!devices.length && !error" class="muted">
          {{ busy ? "正在查询…" : "本站尚未登记设备。" }}
        </p>
        <button
          v-for="d in devices"
          :key="d.id"
          class="device-item"
          :aria-pressed="selected?.id === d.id"
          @click="selected = d"
        >
          <strong>{{ d.name }}</strong><span
            >{{ d.deviceCode }} ·
            {{ connectionLabel(d.connectionStatus) }}</span
          >
        </button>
        <button v-if="cursor" :disabled="busy" @click="load(true)">
          加载更多设备
        </button>
      </section>
      <section v-if="selected" class="panel">
        <div class="heading">
          <div>
            <h2>{{ selected.name }}</h2>
            <p class="muted">
              {{ selected.deviceCode }} ·
              {{ connectionLabel(selected.connectionStatus) }}
            </p>
          </div>
          <div class="actions">
            <button @click="open(selected)">编辑设备</button
            ><button v-if="canIssueKey" @click="showKeyDialog(selected)">
              设备心跳密钥
            </button>
          </div>
        </div>
        <p v-if="selected.manufacturer || selected.model">
          {{
            [selected.manufacturer, selected.model].filter(Boolean).join(" · ")
          }}
        </p>
        <p v-if="selected.lastHeartbeatAt">
          最近心跳 ·
          {{ new Date(selected.lastHeartbeatAt).toLocaleString("zh-CN") }}
        </p>
        <GunPanel :key="`${selected.id}/${refreshNumber}`" :device="selected" />
      </section>
    </div>
    <el-dialog
      :model-value="!!keyDevice"
      title="设备心跳密钥"
      width="480px"
      :show-close="!issuing"
      :close-on-click-modal="!issuing"
      :close-on-press-escape="!issuing"
      @close="
        keyDevice = null;
        issuedKey = '';
      "
    >
      <p>{{ keyDevice?.deviceCode }}</p>
      <template v-if="issuedKey"
        ><label>新密钥（仅此次显示）<input readonly :value="issuedKey" /></label
        ><button
          @click="
            keyDevice = null;
            issuedKey = '';
          "
        >
          完成
        </button></template
      >
      <template v-else
        ><p>签发后旧密钥立即失效，设备使用新密钥上报后恢复在线。</p>
        <button class="primary" :disabled="issuing" @click="issueKey">
          签发新密钥
        </button></template
      >
      <p v-if="keyError" class="error" role="alert">{{ keyError }}</p>
    </el-dialog>
    <el-dialog
      v-model="dialog"
      destroy-on-close
      :title="editing ? '编辑设备' : '登记设备'"
      width="500px"
      ><form @submit.prevent="save">
        <label
          >设备编号<input
            v-model.trim="form.deviceCode"
            :disabled="!!editing"
            required
            maxlength="64"
            pattern="[A-Za-z0-9_\-]+" /></label
        ><label
          >设备名称<input v-model.trim="form.name" required maxlength="128"
        /></label>
        <div class="grid">
          <label
            >厂商<input
              v-model.trim="form.manufacturer"
              maxlength="128" /></label
          ><label
            >型号<input v-model.trim="form.model" maxlength="128"
          /></label>
        </div>
        <p v-if="formError" class="error" role="alert">{{ formError }}</p>
        <button class="primary" :disabled="saving">保存设备</button>
      </form></el-dialog
    >
  </main>
</template>
<style scoped>
.back {
  color: #fff;
}
.equipment-layout {
  display: grid;
  grid-template-columns: minmax(240px, 1fr) minmax(0, 2fr);
  gap: 16px;
  align-items: start;
}
.device-item {
  display: grid;
  gap: 6px;
  text-align: left;
  width: 100%;
  margin: 0 0 8px;
}
.device-item[aria-pressed="true"] {
  background: #edf6f1;
  border-color: var(--brand);
}
.device-item span {
  font-size: 13px;
  font-weight: 400;
  color: #506960;
}
.panel h2 {
  margin: 0 0 12px;
}
.heading p {
  margin: 0;
}
@media (max-width: 730px) {
  .equipment-layout {
    grid-template-columns: 1fr;
  }
}
</style>
