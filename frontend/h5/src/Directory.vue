<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { Button as VanButton, Icon as VanIcon } from "vant";
import PriceQuote from "./PriceQuote.vue";
import type { CurrentPrice } from "../../shared/pricing";
import {
  api,
  errorText,
  type Page,
  type Station,
  type ResponseBody,
} from "../../shared/api";
type NearbyStation = Station & { distanceMeters: number };
const directoryRows = ref<Station[]>([]),
  cursor = ref<string | null>(null),
  busy = ref(false),
  error = ref("");
const nearbyRows = ref<NearbyStation[] | null>(null),
  locating = ref(false),
  locationError = ref("");
const rows = computed<(Station & { distanceMeters?: number })[]>(() => nearbyRows.value ?? directoryRows.value);
const priceStation = ref(""),
  price = ref<CurrentPrice | null>(null),
  priceBusy = ref(false),
  priceError = ref("");
let priceRequest = 0;
let active = true;
function clearPrice() {
  priceRequest++;
  priceStation.value = "";
}
async function lookupPrice(id: string) {
  const request = ++priceRequest;
  priceStation.value = id;
  priceBusy.value = true;
  priceError.value = "";
  try {
    const { data } = await api.get<ResponseBody<CurrentPrice | null>>(
      `/stations/${id}/current-price`,
    );
    if (request === priceRequest) price.value = data.data;
  } catch (e) {
    if (request === priceRequest) priceError.value = errorText(e);
  } finally {
    if (request === priceRequest) priceBusy.value = false;
  }
}
async function load(more = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<Page<Station>>>("/stations", {
      params: { afterId: more ? cursor.value : "0" },
    });
    if (!more && nearbyRows.value === null) clearPrice();
    directoryRows.value = more ? [...directoryRows.value, ...data.data.items] : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
class LocationError extends Error {}

function position() {
  return new Promise<GeolocationCoordinates>((resolve, reject) => {
    if (!navigator.geolocation) {
      reject(new LocationError("当前浏览器不支持定位，请确认在安全页面访问。"));
      return;
    }
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => resolve(coords),
      ({ code }) => reject(new LocationError(code === 1 ? "未获得定位权限。" :
        code === 3 ? "定位超时，请重试。" : "暂时无法获取位置。")),
      { timeout: 8000, maximumAge: 0 },
    );
  });
}
function showDirectory() {
  if (nearbyRows.value !== null) clearPrice();
  nearbyRows.value = null;
  locationError.value = "";
}
async function findNearby() {
  if (locating.value) return;
  locating.value = true;
  locationError.value = "";
  try {
    const coords = await position();
    if (!active) return;
    const { data } = await api.post<ResponseBody<NearbyStation[]>>("/stations/nearby", {
      longitude: Number(coords.longitude.toFixed(5)),
      latitude: Number(coords.latitude.toFixed(5)),
    });
    if (!active) return;
    clearPrice();
    nearbyRows.value = data.data;
  } catch (cause) {
    if (!active) return;
    showDirectory();
    locationError.value = cause instanceof LocationError
      ? cause.message : `附近站点查询失败：${errorText(cause)}。`;
  } finally {
    locating.value = false;
  }
}
function distanceLabel(meters: number) {
  if (meters === 0) return "不足 1 米";
  return meters < 1000 ? `${meters} 米` : `${(meters / 1000).toFixed(1)} 公里`;
}
onMounted(() => load());
onBeforeUnmount(() => { active = false; });
</script>
<template>
  <main class="directory">
    <header class="directory-hero">
      <h1>找充电站</h1>
      <p v-if="rows.length">
        已显示
        <b>{{ rows.length }}</b>
        个营业站点
      </p>
      <a
        class="photo-credit"
        href="./licenses/ev-charge.txt"
        target="_blank"
        rel="noopener"
        aria-label="查看首页照片的作者与使用许可"
      >
        图 / OregonDOT
      </a>
    </header>
    <div class="list-heading">
      <h2>{{ nearbyRows === null ? "站点列表" : "附近站点" }}</h2>
      <router-link class="coupon-link" to="/coupons?tab=claim"
        ><van-icon name="coupon-o" /> 领券中心</router-link
      >
      <van-button
        v-if="nearbyRows === null"
        plain
        round
        icon="replay"
        aria-label="刷新站点"
        size="small"
        :loading="busy"
        @click="load()"
      >
        刷新站点
      </van-button>
    </div>
    <div class="nearby-actions">
      <van-button size="small" round plain icon="location-o" :loading="locating" @click="findNearby">
        {{ nearbyRows === null ? "查找附近站点" : "重新定位" }}
      </van-button>
      <van-button v-if="nearbyRows !== null" size="small" round plain :disabled="locating" @click="showDirectory">
        查看全部站点
      </van-button>
      <small v-else>点按后使用定位</small>
    </div>
    <p v-if="locationError" class="state error" role="alert">{{ locationError }}可继续浏览站点列表。</p>
    <p v-if="nearbyRows === null && error" role="alert" class="state error">{{ error }}</p>
    <p v-else-if="nearbyRows === null && busy && !rows.length" class="state" role="status">
      正在查询站点…
    </p>
    <p v-else-if="!rows.length" class="state" role="status">
      {{ nearbyRows === null ? "当前还没有公开站点。" : "20 公里内未找到有坐标的营业站点。" }}
    </p>
    <article v-for="s in rows" :key="s.id" class="station">
      <header>
        <h3>{{ s.name }}</h3>
        <span v-if="s.city" class="city">{{ s.city }}</span>
      </header>
      <p>
        <van-icon name="location-o" aria-hidden="true" />
        {{ s.address }}
      </p>
      <p v-if="s.openingHours">
        <van-icon name="clock-o" aria-hidden="true" />
        <span>营业时间 · {{ s.openingHours }}</span>
      </p>
      <p v-if="s.distanceMeters !== undefined">直线距离 · {{ distanceLabel(s.distanceMeters) }}</p>
      <div class="station-actions">
        <a
          v-if="s.contactPhone"
          :href="'tel:' + s.contactPhone"
          :aria-label="`拨打站点电话 ${s.contactPhone}`"
        >
          <van-icon name="phone-o" aria-hidden="true" />
          {{ s.contactPhone }}
        </a>
        <van-button
          class="price-button"
          size="small"
          round
          :loading="priceStation === s.id && priceBusy"
          @click="lookupPrice(s.id)"
        >
          {{ priceStation === s.id ? "刷新费率" : "查看费率" }}
          <van-icon name="arrow" aria-hidden="true" />
        </van-button>
      </div>
      <div
        v-if="priceStation === s.id && !priceBusy"
        class="price-detail"
        aria-live="polite"
      >
        <p v-if="priceError" class="error">{{ priceError }}</p>
        <PriceQuote v-else :price="price" />
      </div>
    </article>
    <van-button v-if="nearbyRows === null && cursor" block plain :loading="busy" @click="load(true)">
      加载更多站点
    </van-button>
  </main>
</template>
<style scoped>
.directory {
  padding: 16px clamp(14px, 4vw, 24px) 12px;
}
.directory-hero {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  border-radius: 18px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  min-height: clamp(144px, 37vw, 190px);
  padding: 22px;
  color: white;
  background: #164633;
}
.directory-hero::before,
.directory-hero::after {
  content: "";
  position: absolute;
  inset: 0;
  z-index: -1;
}
.directory-hero::before {
  left: 33%;
  background: url("./assets/charging-plug.webp") 63% 56% / cover no-repeat;
  filter: saturate(0.45);
}
.directory-hero::after {
  background: linear-gradient(
    92deg,
    #143b2c 18%,
    #143b2cf5 34%,
    #143b2c85 60%,
    #143b2c0a 92%
  );
}
.directory-hero h1 {
  margin: 0;
  font-size: clamp(32px, 7.7vw, 43px);
  letter-spacing: -0.045em;
}
.directory-hero p {
  margin: 7px 0 0;
  color: #ecf4e9;
  font-size: 14px;
}
.directory-hero b {
  color: #def58e;
  font-variant-numeric: tabular-nums;
}
.photo-credit {
  position: absolute;
  right: 8px;
  bottom: 5px;
  padding: 5px 6px;
  color: #fff;
  background: #153428b8;
  border-radius: 5px;
  font-size: 10px;
  text-decoration: none;
}
.list-heading,
.station header,
.station-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.list-heading {
  margin: 16px 2px 8px;
}
.list-heading h2 {
  margin: 0;
  font-size: 19px;
}
.coupon-link {
  margin-left: auto;
  color: var(--brand);
  font-size: 14px;
  padding-block: 12px;
}
.list-heading .van-button {
  border-color: transparent;
  background: transparent;
  font-size: 14px;
  color: var(--brand);
}
.nearby-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin: 0 2px 12px;
  color: var(--muted);
}
.nearby-actions .van-button {
  color: var(--brand);
}
.station,
.state {
  margin: 0 0 12px;
  padding: 17px 18px 10px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 16px;
}
.state {
  padding: 20px;
  color: var(--muted);
}
.station header {
  align-items: baseline;
  margin-bottom: 12px;
}
.station h3 {
  margin: 0;
  font-size: 19px;
  line-height: 1.4;
}
.city {
  flex: none;
  max-width: 36%;
  color: #495c6b;
  background: #f0f3f6;
  border-radius: 6px;
  padding: 3px 7px;
  font-size: 12px;
}
.station > p,
.station-actions a {
  display: flex;
  align-items: baseline;
  gap: 7px;
  margin: 6px 0;
  color: var(--muted);
  line-height: 1.6;
  font-size: 14px;
}
.station > p .van-icon,
.station-actions a .van-icon {
  color: var(--brand);
  font-size: 16px;
}
.station-actions {
  flex-wrap: wrap;
  gap: 2px 12px;
  margin-top: 12px;
  border-top: 1px solid var(--line);
  padding-top: 5px;
}
.station-actions a {
  align-items: center;
  min-height: 44px;
  margin: 0;
  color: var(--brand);
  text-decoration: none;
}
.price-button {
  margin-left: auto;
  border: none;
  color: var(--brand);
  background: #eef4fb;
  font-weight: 650;
}
.price-button .van-icon {
  margin-left: 3px;
}
.price-detail {
  border-top: 1px solid var(--line);
  margin-top: 7px;
  padding: 12px 0 0;
  font-size: 14px;
}
.state.error {
  color: #9f302b;
}
</style>
