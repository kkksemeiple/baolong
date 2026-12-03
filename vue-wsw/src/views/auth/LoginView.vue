<script setup lang="ts">
/**
 * 登录页（UA-02）
 *
 * 对应需求：
 * - 输入账号密码登录
 * - 校验失败给出提示（不区分"账号不存在"和"密码错误"，防账号枚举）
 * - 成功后签发凭证、跳转到原本要去的页面
 * - 连续 5 次失败锁定 10 分钟（由后端判定，这里负责把错误信息展示出来）
 * - 支持退出登录（在其他页面）
 *
 * 视觉：墨绿色品牌区 + Q 版恐龙探头插画 + 黄色华文琥珀标题。
 */
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'

import DinoLogo from '@/components/brand/DinoLogo.vue'
import DinoPeek from '@/components/brand/DinoPeek.vue'
import titleLogo from '@/assets/brand/title-logo.webp'
import { useAppStore } from '@/stores/app'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()
const appStore = useAppStore()

const formRef = ref<FormInstance>()
const loading = ref(false)

const form = reactive({
  username: '',
  password: '',
})

const rules: FormRules = {
  username: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 8, max: 20, message: '密码长度为 8-20 位', trigger: 'blur' },
  ],
}

/** 是否处于 Mock 模式：是的话提示可用的演示账号 */
const isMock = import.meta.env.VITE_USE_MOCK === 'true'

async function handleLogin() {
  if (!formRef.value) return

  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  loading.value = true
  try {
    await userStore.login(form.username, form.password)
    await appStore.refreshUnread()

    ElMessage.success('登录成功')

    // 登录后回到原本要访问的页面；没有则进任务大厅
    const redirect = (route.query.redirect as string) || '/tasks'
    router.replace(redirect)
  } catch {
    // 错误提示已由 axios 拦截器统一弹出，这里无需重复提示
  } finally {
    loading.value = false
  }
}

/** 一键填充演示账号，方便答辩演示 */
function fillDemo() {
  form.username = 'linxiaoman'
  form.password = 'abc12345'
}
</script>

<template>
  <div class="auth-page">
    <!-- 左侧品牌区：上标题 / 下恐龙 + 平台优点 -->
    <aside class="brand-panel">
      <div class="brand-top">
        <img :src="titleLogo" alt="暴龙万事屋" class="brand-title-img" />
        <p class="brand-sub">校园委托互助平台</p>
      </div>

      <div class="brand-bottom">
        <div class="dino-stage">
          <DinoPeek />
        </div>

        <ul class="brand-points">
          <li>发一条委托，找同校的人帮忙</li>
          <li>全流程留痕，纠纷可仲裁</li>
          <li>学号实名认证，交易更放心</li>
        </ul>
      </div>
    </aside>

    <!-- 右侧表单区 -->
    <main class="form-panel">
      <div class="form-box">
        <!-- 窄屏折叠态：小恐龙 + 缩小版品牌名 -->
        <div class="compact-brand">
          <DinoLogo :size="56" />
          <img :src="titleLogo" alt="暴龙万事屋" class="compact-title-img" />
        </div>

        <h2 class="form-title">登录</h2>
        <p class="form-sub">还没有账号？<router-link to="/register" class="link">立即注册</router-link></p>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          size="large"
          @submit.prevent
        >
          <el-form-item label="账号" prop="username">
            <el-input
              v-model="form.username"
              placeholder="请输入账号"
              :prefix-icon="'User'"
              clearable
              @keyup.enter="handleLogin"
            />
          </el-form-item>

          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              type="password"
              placeholder="请输入密码"
              :prefix-icon="'Lock'"
              show-password
              @keyup.enter="handleLogin"
            />
          </el-form-item>

          <div class="form-extra">
            <router-link to="/forgot-password" class="link">忘记密码？</router-link>
          </div>

          <el-button
            type="primary"
            class="submit"
            :loading="loading"
            @click="handleLogin"
          >
            登 录
          </el-button>
        </el-form>

        <el-alert
          v-if="isMock"
          class="mock-tip"
          type="info"
          :closable="false"
          show-icon
          title="当前为演示模式（未连接后端）"
        >
          <template #default>
            演示账号：<b>linxiaoman</b> / <b>abc12345</b>
            <el-button link type="primary" @click="fillDemo">一键填入</el-button>
          </template>
        </el-alert>

        <p class="agreement">
          登录即表示同意《用户协议》与《隐私政策》。平台内屋币不可充值、提现或转让。
        </p>
      </div>
    </main>
  </div>
</template>

<style scoped>
.auth-page {
  display: flex;
  min-height: 100vh;
  background: #fff;
}

/* ============================================================
 * 左侧品牌区
 * ============================================================ */
.brand-panel {
  display: flex;
  flex-direction: column;
  width: 46%;
  color: #fff;
  background: var(--wsw-deep);
  overflow: hidden;
}

.brand-top {
  position: relative;
  display: flex;
  flex: 0 0 43%;
  flex-direction: column;
  justify-content: flex-start;
  padding: 120px 56px 20px 84px;
  background:
    radial-gradient(120% 90% at 15% 0%, rgba(255, 255, 255, 0.08), transparent 55%),
    var(--wsw-deep);
}

/* 上下两块之间的柔和分割线 */
.brand-top::after {
  content: '';
  position: absolute;
  right: 56px;
  bottom: 0;
  left: 56px;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.28), transparent);
}

.brand-title-img {
  display: block;
  width: min(100%, 540px);
  height: auto;
  margin: 0;
}

.brand-sub {
  margin: 14px 0 0;
  font-size: 17px;
  letter-spacing: 6px;
  color: rgba(255, 255, 255, 0.9);
}

.brand-bottom {
  position: relative;
  display: flex;
  flex: 1;
  align-items: stretch;
  gap: 4px;
  padding: 18px 28px 0 0;
  background:
    radial-gradient(90% 80% at 100% 100%, rgba(255, 255, 255, 0.06), transparent 60%),
    var(--wsw-deeper);
}

.dino-stage {
  position: relative;
  flex: 0 0 44%;
  min-width: 0;
}

.brand-points {
  flex: 1;
  align-self: center;
  margin: 0;
  padding: 0 20px 16px 8px;
  list-style: none;
  font-size: 16px;
  line-height: 1.7;
  transform: translate(12px, 10px);
}

.brand-points li {
  position: relative;
  padding: 10px 0 10px 26px;
  color: rgba(255, 255, 255, 0.92);
  white-space: nowrap;
}

.brand-points li + li {
  border-top: 1px dashed rgba(255, 255, 255, 0.12);
}

.brand-points li::before {
  content: '';
  position: absolute;
  top: 18px;
  left: 2px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--wsw-yellow);
  box-shadow: 0 0 0 4px rgba(246, 196, 69, 0.16);
}

/* ============================================================
 * 右侧表单区
 * ============================================================ */
.form-panel {
  display: flex;
  flex: 1;
  align-items: center;
  justify-content: center;
  padding: 40px 24px;
  background: #fff;
}

.form-box {
  width: 100%;
  max-width: 380px;
}

/* 窄屏折叠态品牌标识（默认隐藏） */
.compact-brand {
  display: none;
  align-items: center;
  gap: 12px;
  margin-bottom: 22px;
}

.compact-title-img {
  display: block;
  width: 180px;
  height: auto;
}

.form-title {
  margin: 0 0 6px;
  font-size: 26px;
  color: var(--wsw-text);
}

.form-sub {
  margin: 0 0 28px;
  font-size: 13px;
  color: var(--wsw-muted);
}

.link {
  color: var(--wsw-primary);
  font-weight: 600;
}

.form-extra {
  display: flex;
  justify-content: flex-end;
  margin: -6px 0 18px;
  font-size: 13px;
}

.submit {
  width: 100%;
  height: 44px;
  font-size: 15px;
  letter-spacing: 4px;
}

.mock-tip {
  margin-top: 20px;
}

.agreement {
  margin-top: 24px;
  font-size: 12px;
  line-height: 1.7;
  color: #b3c0b7;
  text-align: center;
}

/* ============================================================
 * 响应式：文字即将放不下时立即隐藏左栏，改为紧凑品牌标识
 * ============================================================ */
@media (max-width: 1120px) {
  .brand-panel {
    display: none;
  }

  .compact-brand {
    display: flex;
  }
}
</style>
