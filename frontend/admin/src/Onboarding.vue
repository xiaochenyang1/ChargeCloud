<script setup lang="ts">
import { ElButton, ElForm, ElFormItem, ElInput } from "element-plus";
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
  <el-form label-position="top" class="panel" @submit.prevent="submit">
    <h1>运营商入驻</h1>
    <div class="grid">
      <el-form-item label-position="top" label="运营商名称">
        <el-input required maxlength="128" v-model.trim="form.name" />
      </el-form-item>
      <el-form-item label-position="top" label="运营商编号">
        <el-input
          required
          pattern="[A-Za-z0-9_\-]+"
          maxlength="64"
          v-model.trim="form.tenantCode"
        />
      </el-form-item>
      <el-form-item label-position="top" label="管理员账号">
        <el-input
          required
          maxlength="64"
          v-model.trim="form.username"
          autocomplete="off"
        />
      </el-form-item>
      <el-form-item label-position="top" label="管理员密码">
        <el-input
          required
          type="password"
          minlength="8"
          maxlength="72"
          v-model="form.password"
          autocomplete="new-password"
          show-password
        />
      </el-form-item>
    </div>
    <el-form-item label-position="top" label="开通事由">
      <el-input
        required
        maxlength="255"
        :rows="2"
        v-model.trim="form.reason"
        type="textarea"
      />
    </el-form-item>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="result" class="notice" role="status">{{ result }}</p>
    <el-button type="primary" :disabled="busy" native-type="submit">
      开通运营商
    </el-button>
  </el-form>
</template>
