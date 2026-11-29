<script setup lang="ts">
import { ElButton, ElConfigProvider } from "element-plus";
import { useRouter, useRoute } from "vue-router";
import zhCn from "element-plus/es/locale/lang/zh-cn";
import { useSession } from "./session";
const router = useRouter(),
  route = useRoute(),
  session = useSession();
function logout() {
  session.clear();
  void router.replace("/login");
}
</script>
<template>
  <el-config-provider :locale="zhCn">
    <header class="top">
      <div class="bar-inner">
        <router-link class="brand" to="/">
          <span class="mark" aria-hidden="true">ϟ</span>
          星能充
          <small>运营管理</small>
        </router-link>
        <div v-if="session.token" class="bar-links">
          <router-link v-if="route.path !== '/'" to="/">
            返回站点管理
          </router-link>
          <el-button text @click="logout">退出登录</el-button>
        </div>
      </div>
    </header>
    <router-view v-slot="{ Component, route: viewRoute }">
      <component :is="Component" :key="viewRoute.path" />
    </router-view>
  </el-config-provider>
</template>
