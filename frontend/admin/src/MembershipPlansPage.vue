<script setup lang="ts">
import { ElButton, ElForm, ElFormItem, ElInput } from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { api, errorText, type Page, type ResponseBody } from "../../shared/api";
import axios from "axios";
import { requestId } from "../../shared/requestId";
import {
  giftCouponLabel,
  giftDraft,
  type GiftCouponDraft,
  type MemberPlan,
} from "../../shared/membership";
import { couponRequest } from "../../shared/couponCampaigns";
import MembershipCouponFields from "./MembershipCouponFields.vue";
const props = defineProps<{ tenantId: string }>();
const base = computed(
  () => `/admin/operators/${props.tenantId}/membership-plans`,
);
const plans = ref<MemberPlan[]>([]),
  cursor = ref<string | null>(null),
  ready = ref(false),
  reading = ref(false),
  saving = ref(false);
const error = ref(""),
  notice = ref("");
const editor = ref<{
  plan: MemberPlan | null;
  requestId: string;
  name: string;
  price: string;
  durationDays: string;
  giftPoints: string;
  giftCoupon: GiftCouponDraft | null;
  benefits: string;
} | null>(null);
let read: AbortController | undefined, write: AbortController | undefined;
function showError(e: unknown) {
  error.value = errorText(e);
  if (
    axios.isAxiosError(e) &&
    e.response?.status === 404 &&
    e.response.data?.code !== "COUPON_STATION_UNAVAILABLE"
  ) {
    ready.value = false;
    plans.value = [];
    cursor.value = null;
    editor.value = null;
  }
}

async function load(more = false) {
  read?.abort();
  const signal = (read = new AbortController()).signal;
  error.value = "";
  reading.value = true;
  try {
    const { data } = await api.get<ResponseBody<Page<MemberPlan>>>(base.value, {
      params: { afterId: more ? cursor.value : undefined },
      signal,
    });
    if (signal.aborted) return;
    plans.value = more ? plans.value.concat(data.data.items) : data.data.items;
    cursor.value = data.data.nextAfterId;
    ready.value = true;
  } catch (e) {
    if (!signal.aborted) showError(e);
  } finally {
    if (!signal.aborted) reading.value = false;
  }
}
function resetScope() {
  write?.abort();
  saving.value = false;
  ready.value = false;
  plans.value = [];
  cursor.value = null;
  editor.value = null;
  notice.value = "";
  void load();
}
watch(() => props.tenantId, resetScope, { immediate: true });
onBeforeUnmount(() => {
  read?.abort();
  write?.abort();
});
function open(plan: MemberPlan | null) {
  notice.value = "";
  error.value = "";
  editor.value = {
    plan,
    requestId: plan ? "" : requestId(),
    name: plan?.name ?? "",
    price: plan?.price ?? "",
    durationDays: plan ? String(plan.durationDays) : "",
    giftPoints: String(plan?.giftPoints ?? 0),
    giftCoupon: plan?.giftCoupon ? giftDraft(plan.giftCoupon) : null,
    benefits: plan?.benefits ?? "",
  };
}
async function change(publication?: MemberPlan) {
  const form = editor.value;
  if (saving.value || (!publication && !form)) return;
  const signal = (write = new AbortController()).signal;
  saving.value = true;
  error.value = "";
  notice.value = "";
  try {
    let saved: MemberPlan;
    if (publication) {
      const { data } = await api.put<ResponseBody<MemberPlan>>(
        `${base.value}/${publication.id}/publication`,
        null,
        {
          signal,
          params: {
            expectedRevision: publication.revision,
            published: !publication.published,
          },
        },
      );
      if (signal.aborted) return;
      saved = data.data;
      notice.value = `${saved.name}已${saved.published ? "上架" : "下架"}。`;
    } else if (form) {
      if (
        !/^(0|[1-9]\d{0,6})$/.test(form.giftPoints) ||
        Number(form.giftPoints) > 1000000
      ) {
        error.value = "赠送积分须为 0 至 1000000 的整数。";
        return;
      }
      const body = {
        name: form.name.trim(),
        price: form.price.trim(),
        durationDays: Number(form.durationDays),
        giftPoints: Number(form.giftPoints),
        giftCoupon: form.giftCoupon
          ? {
              ...couponRequest(form.giftCoupon),
              name: form.giftCoupon.name.trim(),
              validDays: Number(form.giftCoupon.validDays),
            }
          : null,
        benefits: form.benefits.trim(),
      };
      const response = form.plan
        ? await api.put<ResponseBody<MemberPlan>>(
            `${base.value}/${form.plan.id}`,
            body,
            { signal, params: { expectedRevision: form.plan.revision } },
          )
        : await api.post<ResponseBody<MemberPlan>>(
            base.value,
            { ...body, requestId: form.requestId },
            { signal },
          );
      saved = response.data.data;
      if (signal.aborted) return;
      notice.value = form.plan
        ? `已保存${saved.name}。`
        : `已创建草稿「${saved.name}」。`;
      editor.value = null;
    } else return;
    if (signal.aborted) return;
    const index = plans.value.findIndex((p) => p.id === saved.id);
    if (index >= 0) plans.value[index] = saved;
    else if (!cursor.value) plans.value.push(saved);
    else await load();
  } catch (e) {
    if (!signal.aborted) showError(e);
  } finally {
    if (!signal.aborted) saving.value = false;
  }
}
function refresh() {
  editor.value = null;
  notice.value = "";
  void load();
}
</script>
<template>
  <main class="workspace">
    <div class="heading">
      <h1>会员套餐管理</h1>
      <div class="actions">
        <el-button :disabled="reading || saving" @click="refresh">
          {{ editor ? "取消编辑并刷新列表" : "刷新列表" }}
        </el-button>
        <el-button
          v-if="ready"
          type="primary"
          :disabled="!!editor || saving || reading"
          @click="open(null)"
        >
          新建套餐
        </el-button>
      </div>
    </div>
    <p v-if="notice" class="notice" role="status">{{ notice }}</p>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <el-form
      label-position="top"
      v-if="editor"
      class="panel"
      @submit.prevent="change()"
    >
      <h2>{{ editor.plan ? "编辑套餐" : "新建套餐草稿" }}</h2>
      <el-form-item label-position="top" label="套餐名称">
        <el-input
          v-model.trim="editor.name"
          required
          maxlength="64"
          :disabled="saving"
        />
      </el-form-item>
      <div class="grid">
        <el-form-item label-position="top" label="价格（元）">
          <el-input
            v-model.trim="editor.price"
            required
            inputmode="decimal"
            pattern="[0-9]{1,8}(\.[0-9]{1,2})?"
            title="正数，最多两位小数"
            :disabled="saving"
          />
        </el-form-item>
        <el-form-item label-position="top" label="有效天数">
          <el-input
            v-model="editor.durationDays"
            required
            type="number"
            min="1"
            max="2147483647"
            step="1"
            :disabled="saving"
          />
        </el-form-item>
      </div>
      <el-form-item label-position="top" label="权益说明">
        <el-input
          v-model.trim="editor.benefits"
          :rows="4"
          maxlength="1000"
          required
          :disabled="saving"
          type="textarea"
        />
      </el-form-item>
      <el-form-item label-position="top" label="每次开通或续费赠送积分">
        <el-input
          v-model.trim="editor.giftPoints"
          inputmode="numeric"
          required
          :disabled="saving"
        />
      </el-form-item>
      <p class="muted">
        填 0 表示不赠送。每张购买单按下单时的分值，在付款确认后发放一次。
      </p>
      <MembershipCouponFields
        v-model="editor.giftCoupon"
        :tenant-id="tenantId"
        :original="editor.plan?.giftCoupon"
        :disabled="saving"
      />
      <p v-if="editor.plan?.published">
        保存后，车主会看到更新后的价格、期限和权益。
      </p>
      <div class="actions">
        <el-button native-type="submit" type="primary" :disabled="saving">
          {{ editor.plan ? "保存修改" : "保存草稿" }}
        </el-button>
        <el-button
          native-type="button"
          :disabled="saving"
          @click="editor = null"
        >
          取消
        </el-button>
      </div>
    </el-form>
    <section class="panel" aria-label="套餐列表">
      <p v-if="reading" role="status">正在读取套餐…</p>
      <p v-else-if="ready && !plans.length">暂无会员套餐。</p>
      <article v-for="p in plans" :key="p.id" class="plan">
        <div>
          <h2>{{ p.name }}</h2>
          <p>
            {{ p.operatorName }} · ¥{{ p.price }} / {{ p.durationDays }} 天 ·
            {{ p.published ? "已上架" : "未上架" }}
          </p>
          <p class="benefits">{{ p.benefits }}</p>
          <p v-if="p.giftCoupon">
            每次付款赠一张：{{ giftCouponLabel(p.giftCoupon) }}
          </p>
          <p v-if="p.published && p.giftCouponStationAvailable === false">
            暂停销售：赠券站点已撤回或停业。更换赠券站点、取消赠券或恢复站点营业后，车主才可新购。
          </p>
          <p>
            {{
              p.giftPoints ? `开通或续费赠送 ${p.giftPoints} 分` : "不赠送积分"
            }}
          </p>
        </div>
        <div class="actions">
          <el-button :disabled="!!editor || saving || reading" @click="open(p)">
            编辑
          </el-button>
          <el-button
            :disabled="!!editor || saving || reading"
            @click="change(p)"
          >
            {{ p.published ? "下架" : "上架" }}
          </el-button>
        </div>
      </article>
      <el-button
        v-if="cursor"
        :disabled="reading || saving"
        @click="load(true)"
      >
        加载更多
      </el-button>
    </section>
  </main>
</template>
<style scoped>
.panel {
  margin: 16px 0;
}
.plan {
  border-bottom: 1px solid var(--line);
  padding: 12px 0;
  display: flex;
  gap: 14px;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
}
.plan:last-of-type {
  border-bottom: 0;
}
.plan h2,
form h2 {
  font-size: 1.15rem;
}
.plan p {
  margin: 0.4rem 0;
}
.benefits {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.heading {
  margin-top: 18px;
}
</style>
