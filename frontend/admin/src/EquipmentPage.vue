<script setup lang="ts">
import { ElButton, ElDialog, ElForm, ElFormItem, ElInput, ElMessageBox } from "element-plus";
import { onMounted, reactive, ref } from "vue";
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
const changingMaintenance = ref(false);

async function changeMaintenance(device: Device) {
  if (changingMaintenance.value) return;
  const enabled = !device.maintenanceEnabled;
  const title = enabled ? "开启维护" : "解除维护";
  changingMaintenance.value = true;
  try {
    await ElMessageBox.confirm(
      enabled ? `${device.deviceCode} 将暂停接收新订单，已有订单不受影响。`
        : `${device.deviceCode} 将恢复接单，仍须满足在线、空闲和费率条件。`,
      title, { confirmButtonText: title, cancelButtonText: "取消", type: "warning" },
    );
    error.value = "";
    const { data } = await api.put<ResponseBody<Device>>(`${endpoint}/devices/${device.id}/maintenance`, { enabled });
    devices.value = devices.value.map(item => item.id === device.id ? data.data : item);
    if (selected.value?.id === device.id) selected.value = data.data;
  } catch (cause) {
    if (cause !== "cancel" && cause !== "close") error.value = errorText(cause);
  } finally {
    changingMaintenance.value = false;
  }
}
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
  <main class="workspace">
    <p v-if="station" class="muted">{{ station.name }} · {{ station.city }}</p>
    <div class="heading">
      <h1>设备与充电枪</h1>
      <div class="actions">
        <el-button :disabled="busy || changingMaintenance" @click="load()">刷新</el-button>
        <el-button v-if="station" type="primary" :disabled="changingMaintenance" @click="open(null)">
          登记设备
        </el-button>
      </div>
    </div>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <div class="equipment-layout">
      <section class="panel">
        <h2>充电设备</h2>
        <p v-if="!devices.length && !error" class="muted">
          {{ busy ? "正在查询…" : "本站尚未登记设备。" }}
        </p>
        <el-button
          v-for="d in devices"
          :key="d.id"
          class="device-item"
          :aria-pressed="selected?.id === d.id"
          @click="selected = d"
        >
          <strong>{{ d.name }}</strong>
          <span>
            {{ d.deviceCode }} · {{ connectionLabel(d.connectionStatus) }}
            <span v-if="d.maintenanceEnabled"> · 维护中</span>
          </span>
        </el-button>
        <el-button v-if="cursor" :disabled="busy || changingMaintenance" @click="load(true)">
          加载更多设备
        </el-button>
      </section>
      <section v-if="selected" class="panel">
        <div class="heading">
          <div>
            <h2>{{ selected.name }}</h2>
            <p class="muted">
              {{ selected.deviceCode }} ·
              {{ connectionLabel(selected.connectionStatus) }}
              <span v-if="selected.maintenanceEnabled"> · 维护中</span>
            </p>
          </div>
          <div class="actions">
            <el-button @click="$router.push(`/stations/${stationId}/devices/${selected.id}/runtime-history`)">运行历史</el-button>
            <el-button :disabled="busy || changingMaintenance" @click="changeMaintenance(selected)">
              {{ selected.maintenanceEnabled ? "解除维护" : "开启维护" }}
            </el-button>
            <el-button :disabled="changingMaintenance" @click="open(selected)">编辑设备</el-button>
            <el-button v-if="canIssueKey" :disabled="changingMaintenance" @click="showKeyDialog(selected)">
              设备心跳密钥
            </el-button>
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
      <template v-if="issuedKey">
        <el-form-item label-position="top" label="新密钥（仅此次显示）">
          <el-input readonly :model-value="issuedKey" />
        </el-form-item>
        <el-button
          @click="
            keyDevice = null;
            issuedKey = '';
          "
        >
          完成
        </el-button>
      </template>
      <template v-else>
        <p>签发后旧密钥立即失效，设备使用新密钥上报后恢复在线。</p>
        <el-button type="primary" :disabled="issuing" @click="issueKey">
          签发新密钥
        </el-button>
      </template>
      <p v-if="keyError" class="error" role="alert">{{ keyError }}</p>
    </el-dialog>
    <el-dialog
      v-model="dialog"
      destroy-on-close
      :title="editing ? '编辑设备' : '登记设备'"
      width="500px"
    >
      <el-form label-position="top" @submit.prevent="save">
        <el-form-item label-position="top" label="设备编号">
          <el-input
            v-model.trim="form.deviceCode"
            :disabled="!!editing"
            required
            maxlength="64"
            pattern="[A-Za-z0-9_\-]+"
          />
        </el-form-item>
        <el-form-item label-position="top" label="设备名称">
          <el-input v-model.trim="form.name" required maxlength="128" />
        </el-form-item>
        <div class="grid">
          <el-form-item label-position="top" label="厂商">
            <el-input v-model.trim="form.manufacturer" maxlength="128" />
          </el-form-item>
          <el-form-item label-position="top" label="型号">
            <el-input v-model.trim="form.model" maxlength="128" />
          </el-form-item>
        </div>
        <p v-if="formError" class="error" role="alert">{{ formError }}</p>
        <el-button type="primary" :disabled="saving" native-type="submit">
          保存设备
        </el-button>
      </el-form>
    </el-dialog>
  </main>
</template>
<style scoped>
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
  background: var(--el-color-primary-light-9);
  border-color: var(--brand);
}
.device-item span {
  font-size: 13px;
  font-weight: 400;
  color: var(--muted);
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
