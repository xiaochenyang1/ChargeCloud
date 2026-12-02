<script setup lang="ts">
import axios from "axios";
import { ElButton } from "element-plus";
import { onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type Page, type ResponseBody } from "../../shared/api";
import type { LevelGuide } from "../../shared/membershipLevels";
import MemberSpendingPanel from "./MemberSpendingPanel.vue";

interface MemberRow {
  ownerId: string;
  maskedPhone: string;
  balance: string;
  levelRank: number | null;
}
interface DirectoryPage extends Page<MemberRow> {
  guide: LevelGuide;
}
const props = defineProps<{ tenantId: string }>();
const guide = ref<LevelGuide | null>(null),
  rows = ref<MemberRow[]>([]),
  cursor = ref<string | null>(null);
const selectedOwner = ref<string | null>(null);
const rank = ref(""),
  busy = ref(false),
  error = ref(""),
  notice = ref("");
let request: AbortController | undefined;
function reset() {
  guide.value = null;
  rows.value = [];
  cursor.value = null;
  rank.value = "";
  selectedOwner.value = null;
}
function unavailable(message: string) {
  request?.abort();
  reset();
  busy.value = false;
  notice.value = "";
  error.value = message;
}
async function load(more = false) {
  if (more && (busy.value || !cursor.value)) return;
  request?.abort();
  const signal = (request = new AbortController()).signal;
  const revision = guide.value?.revision;
  if (!more) {
    selectedOwner.value = null;
    rows.value = [];
    cursor.value = null;
  }
  busy.value = true;
  error.value = "";
  try {
    const { data } = await api.get<ResponseBody<DirectoryPage>>(
      `/admin/operators/${encodeURIComponent(props.tenantId)}/members`,
      {
        signal,
        params: {
          rank: rank.value === "" ? undefined : Number(rank.value),
          revision,
          afterId: more ? cursor.value : undefined,
        },
      },
    );
    if (signal.aborted) return;
    guide.value = data.data.guide;
    rows.value = more ? rows.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextAfterId;
  } catch (cause) {
    if (signal.aborted) return;
    if (axios.isAxiosError(cause)) {
      if (
        cause.response?.status === 409 &&
        cause.response.data?.code === "MEMBER_DIRECTORY_REVISION_CHANGED" &&
        revision !== undefined
      ) {
        reset();
        notice.value = "等级说明已更新，已重置为全部等级。";
        await load();
        return;
      }
      if ([401, 403, 404].includes(cause.response?.status ?? 0)) {
        reset();
        notice.value = "";
      }
    }
    error.value = errorText(cause);
  } finally {
    if (!signal.aborted) busy.value = false;
  }
}
function selectRank(event: Event) {
  rank.value = (event.target as HTMLSelectElement).value;
  notice.value = "";
  void load();
}
watch(
  () => props.tenantId,
  () => {
    reset();
    notice.value = "";
    void load();
  },
  { immediate: true },
);
onBeforeUnmount(() => request?.abort());
</script>

<template>
  <main class="workspace members">
    <router-link to="/">返回运营后台</router-link>
    <div class="heading">
      <h1>会员列表</h1>
      <el-button :disabled="busy" @click="load()">刷新名单</el-button>
    </div>
    <p>
      只列在本运营商建过充电单、会员购买单或持有本站点券的车主。名单按车主去重，成长等级不代表付费会员资格。
    </p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <section v-if="guide" class="panel" aria-label="运营商会员名单">
      <h2>{{ guide.operatorName }}</h2>
      <p>
        {{
          guide.levels.length
            ? `等级说明版本 ${guide.revision}`
            : guide.revision
              ? `等级说明已撤回（版本 ${guide.revision}），名单保留，暂不判级。`
              : "尚未发布等级说明，名单保留，暂不判级。"
        }}
        ·
        <router-link :to="`/operators/${props.tenantId}/membership-levels`"
          >查看等级配置</router-link
        >
      </p>
      <label for="directory-rank">成长等级</label>
      <select id="directory-rank" :value="rank" @change="selectRank">
        <option value="">全部等级</option>
        <option v-if="!guide.levels.length" value="0">未判级</option>
        <option
          v-for="level in guide.levels"
          :key="level.rank"
          :value="level.rank"
        >
          {{ level.name }}
        </option>
      </select>
      <table v-if="rows.length" aria-label="车主与成长等级">
        <thead>
          <tr>
            <th scope="col">车主编号</th>
            <th scope="col">手机号</th>
            <th scope="col">成长值</th>
            <th scope="col">当前等级</th>
            <th scope="col">消费统计</th>
          </tr>
        </thead>
        <tbody>
          <template v-for="member in rows" :key="member.ownerId">
            <tr>
              <td>
                <router-link :to="{ name: 'operator-member-profile', params: { tenantId: props.tenantId, ownerId: member.ownerId } }"
                  :aria-label="`查看车主 ${member.ownerId} 详情`">{{ member.ownerId }}</router-link>
              </td>
              <td>{{ member.maskedPhone }}</td>
              <td>{{ member.balance }}</td>
              <td>
                {{
                  member.levelRank === null
                    ? "未判级"
                    : guide.levels[member.levelRank - 1].name
                }}
              </td>
              <td>
                <el-button
                  link
                  type="primary"
                  :aria-label="`${selectedOwner === member.ownerId ? '收起' : '查看'}车主 ${member.ownerId} 的消费统计`"
                  :aria-expanded="selectedOwner === member.ownerId"
                  @click="
                    selectedOwner =
                      selectedOwner === member.ownerId ? null : member.ownerId
                  "
                >
                  {{ selectedOwner === member.ownerId ? "收起" : "查看" }}
                </el-button>
              </td>
            </tr>
            <tr v-if="selectedOwner === member.ownerId">
              <td colspan="5">
                <MemberSpendingPanel
                  :tenant-id="props.tenantId"
                  :owner-id="member.ownerId"
                  @unavailable="unavailable"
                />
              </td>
            </tr>
          </template>
        </tbody>
      </table>
      <p v-else-if="!busy && !error">
        {{ rank === "" ? "暂无有业务往来的车主。" : "该等级暂无匹配车主。" }}
      </p>
      <el-button v-if="cursor" :disabled="busy" @click="load(true)"
        >加载更多会员</el-button
      >
    </section>
    <p v-if="busy" role="status">正在读取会员名单…</p>
  </main>
</template>
<style scoped>
.members select {
  margin-inline-start: 8px;
  padding: 6px 10px;
  max-width: 100%;
  border: 1px solid var(--line);
  border-radius: 6px;
  font: inherit;
}
.members table {
  width: 100%;
  border-collapse: collapse;
  margin: 16px 0;
  font-variant-numeric: tabular-nums;
}
.members td,
.members th {
  padding: 10px 6px;
  text-align: left;
  border-bottom: 1px solid var(--line);
  overflow-wrap: anywhere;
}
@media (max-width: 540px) {
  .members table {
    table-layout: fixed;
    font-size: 13px;
  }
  .members th:nth-child(2) {
    width: 35%;
  }
}
</style>
