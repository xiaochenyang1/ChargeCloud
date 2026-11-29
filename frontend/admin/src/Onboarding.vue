<script setup lang="ts">
import { reactive, ref } from "vue";
import { api, errorText } from "../../shared/api";
const initial = () => ({
  tenantCode: "",
  name: "",
  username: "",
  password: "",
  reason: "",
});
const form = reactive(initial()),
  busy = ref(false),
  error = ref(""),
  result = ref("");
async function submit() {
  busy.value = true;
  error.value = "";
  result.value = "";
  try {
    await api.post("/admin/operators", form);
    result.value = `已开通${form.name}，首位管理员 ${form.username} 可以登录。`;
    Object.assign(form, initial());
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <form class="panel" @submit.prevent="submit">
    <h1>运营商入驻</h1>
    <div class="grid">
      <label
        >运营商名称<input
          required
          maxlength="128"
          v-model.trim="form.name" /></label
      ><label
        >运营商编号<input
          required
          pattern="[A-Za-z0-9_\-]+"
          maxlength="64"
          v-model.trim="form.tenantCode" /></label
      ><label
        >管理员账号<input
          required
          maxlength="64"
          v-model.trim="form.username"
          autocomplete="off" /></label
      ><label
        >管理员密码<input
          required
          type="password"
          minlength="8"
          maxlength="72"
          v-model="form.password"
          autocomplete="new-password"
      /></label>
    </div>
    <label
      >开通事由<textarea
        required
        maxlength="255"
        rows="2"
        v-model.trim="form.reason"
      ></textarea>
    </label>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="result" class="notice" role="status">{{ result }}</p>
    <button class="primary" :disabled="busy">开通运营商</button>
  </form>
</template>
