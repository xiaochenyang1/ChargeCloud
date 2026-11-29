<script setup lang="ts">
import { onMounted, ref } from "vue";
import { api, errorText, type ResponseBody } from "../../shared/api";
const props = defineProps<{ stationId: string }>();
const base = `/admin/stations/${props.stationId}/managers`;
const users = ref<string[]>([]),
  busy = ref(false),
  error = ref(""),
  mode = ref("existing"),
  username = ref(""),
  password = ref("");
async function update(action: "load" | "save" | "revoke", target = "") {
  busy.value = true;
  error.value = "";
  try {
    let result;
    if (action === "load") result = await api.get<ResponseBody<string[]>>(base);
    else if (action === "revoke")
      result = await api.delete<ResponseBody<string[]>>(
        `${base}/${encodeURIComponent(target)}`,
      );
    else if (mode.value === "new")
      result = await api.post<ResponseBody<string[]>>(base, {
        username: username.value,
        password: password.value,
      });
    else
      result = await api.put<ResponseBody<string[]>>(
        `${base}/${encodeURIComponent(username.value)}`,
      );
    users.value = result.data.data;
    if (action === "save") {
      username.value = "";
      password.value = "";
    }
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
onMounted(() => update("load"));
</script>
<template>
  <div aria-live="polite">
    <p v-if="!users.length && !busy && !error">尚未分配站长。</p>
    <div class="row" v-for="u in users" :key="u">
      <span>{{ u }}</span
      ><button :disabled="busy" @click="update('revoke', u)">解除授权</button>
    </div>
  </div>
  <form @submit.prevent="update('save')">
    <label
      >分配方式<select v-model="mode">
        <option value="existing">分配已有站长</option>
        <option value="new">开通并分配新站长</option>
      </select></label
    ><label
      >站长账号<input
        v-model.trim="username"
        required
        maxlength="64"
        autocomplete="off" /></label
    ><label v-if="mode === 'new'"
      >站长密码<input
        v-model="password"
        type="password"
        required
        minlength="8"
        maxlength="72"
        autocomplete="new-password"
    /></label>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <button class="primary" :disabled="busy">确认分配</button>
  </form>
</template>
