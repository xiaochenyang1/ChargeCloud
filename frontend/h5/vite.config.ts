import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";

const target = process.env.API_TARGET || "http://127.0.0.1:8080";
export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5174,
    strictPort: true,
    proxy: { "/api": target, "/ws/v1/owner-meter": { target, ws: true } },
  },
});
