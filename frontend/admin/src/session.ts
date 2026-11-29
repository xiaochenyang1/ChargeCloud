import { defineStore } from "pinia";
import { ref } from "vue";
import { api, type ResponseBody } from "../../shared/api";
export const useSession = defineStore("session", () => {
  const token = ref(sessionStorage.getItem("starcharge.token") || "");
  function clear() {
    token.value = "";
    sessionStorage.removeItem("starcharge.token");
  }
  async function signIn(username: string, password: string) {
    const { data } = await api.post<ResponseBody<{ accessToken: string }>>(
      "/admin/login",
      { username, password },
    );
    token.value = data.data.accessToken;
    sessionStorage.setItem("starcharge.token", token.value);
  }
  return { token, clear, signIn };
});
