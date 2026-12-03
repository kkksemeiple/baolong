<script setup lang="ts">
/**
 * 注册页（UA-01）
 *
 * 对应需求：
 * - 填写账号、密码、确认密码、手机号提交注册
 * - 前端校验：账号非空且格式合法、密码长度与强度合规、两次密码一致、手机号格式合法
 * - 账号已存在时提示重复（由后端返回）
 * - 注册成功后自动登录，并跳转到任务大厅
 * - 后端会在同一事务内创建屋币账户并赠送 100 WB
 *
 * 视觉：与登录页一致的墨绿色品牌区 + Q 版恐龙探头插画。
 */
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'

import DinoLogo from '@/components/brand/DinoLogo.vue'
import DinoPeek from '@/components/brand/DinoPeek.vue'
import titleLogo from '@/assets/brand/title-logo.webp'
import { useAppStore } from '@/stores/app'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const userStore = useUserStore()
const appStore = useAppStore()

const formRef = ref<FormInstance>()
const loading = ref(false)
const agreed = ref(false)

const form = reactive({
  username: '',
  nickname: '',
  phone: '',
  password: '',
  confirmPassword: '',
})

/** 密码强度：必须同时包含字母和数字 */
function passwordStrength(value: string): number {
  let score = 0
  if (value.length >= 8) score++
  if (/[a-zA-Z]/.test(value)) score++
  if (/\d/.test(value)) score++
  if (/[^a-zA-Z0-9]/.test(value)) score++
  return Math.min(score, 4)
}

/**
 * 手机号输入归一化：只保留数字、去掉粘贴进来的 +86 / 空格 / 横线 / 括号，最多留 11 位。
 * 粘贴「+86 159 3243 2165」→ 8615932432165 → 去掉前缀 86 → 15932432165。
 * 传参优先用事件里的值，兼容 v-model 的更新时机差异。
 */
function normalizePhone(value?: string) {
  const raw = typeof value === 'string' ? value : form.phone
  form.phone = raw.replace(/\D/g, '').replace(/^86/, '').slice(0, 11)
}

const rules: FormRules = {
  username: [
    { required: true, message: '请输入账号', trigger: 'blur' },
    {
      pattern: /^[a-zA-Z0-9]{3,20}$/,
      message: '账号为 3-20 位字母或数字',
      trigger: 'blur',
    },
  ],
  nickname: [{ max: 20, message: '昵称不超过 20 个字符', trigger: 'blur' }],
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: /^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' },
  ],
  password: [
    { required: true, message: '请设置密码', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        if (!value || value.length < 8 || value.length > 32) {
          callback(new Error('密码长度为 8-20 位'))
          return
        }
        if (!/[a-zA-Z]/.test(value) || !/\d/.test(value)) {
          callback(new Error('密码需同时包含字母和数字'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        if (value !== form.password) {
          callback(new Error('两次输入的密码不一致'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

async function handleRegister() {
  if (!formRef.value) return

  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return

  if (!agreed.value) {
    ElMessage.warning('请先阅读并同意用户协议')
    return
  }

  loading.value = true
  try {
    await userStore.register({
      username: form.username,
      password: form.password,
      confirmPassword: form.confirmPassword,
      phone: form.phone,
      nickname: form.nickname || undefined,
    })
    await appStore.refreshUnread()

    ElMessage.success('注册成功')
    router.replace('/tasks')
  } catch {
    // 失败提示由拦截器统一处理
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-page">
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

    <main class="form-panel">
      <div class="form-box">
        <div class="compact-brand">
          <DinoLogo :size="56" />
          <img :src="titleLogo" alt="暴龙万事屋" class="compact-title-img" />
        </div>

        <h2 class="form-title">创建账号</h2>
        <p class="form-sub">已有账号？<router-link to="/login" class="link">直接登录</router-link></p>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          size="large"
          @submit.prevent
        >
          <el-form-item label="账号" prop="username">
            <el-input v-model="form.username" placeholder="3-20 位字母或数字" clearable />
          </el-form-item>

          <el-form-item label="昵称（可选）" prop="nickname">
            <el-input v-model="form.nickname" placeholder="不填则默认使用账号" clearable />
          </el-form-item>

          <el-form-item label="手机号" prop="phone">
            <!-- 不要加 maxlength：粘贴「+86 159 3243 2165」时会先把前 11 个字符截断（+86 159 324），
                 再交给 normalizePhone 就只剩 6 位数字。这里让 normalizePhone 自己去重、去符号、截 11 位。 -->
            <el-input
              v-model="form.phone"
              placeholder="粘贴手机号即可，会自动去掉 +86、空格和横线"
              clearable
              @input="normalizePhone"
            />
          </el-form-item>

          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" type="password" placeholder="8-20 位，含字母和数字" show-password />
            <div v-if="form.password" class="strength">
              <span
                v-for="i in 4"
                :key="i"
                class="bar"
                :class="{ on: passwordStrength(form.password) >= i }"
              />
              <span class="strength-text">
                {{ ['很弱', '较弱', '一般', '较强'][passwordStrength(form.password) - 1] ?? '很弱' }}
              </span>
            </div>
          </el-form-item>

          <el-form-item label="确认密码" prop="confirmPassword">
            <el-input
              v-model="form.confirmPassword"
              type="password"
              placeholder="请再次输入密码"
              show-password
              @keyup.enter="handleRegister"
            />
          </el-form-item>

          <el-checkbox v-model="agreed" class="agree">
            我已阅读并同意《用户协议》与《隐私政策》
          </el-checkbox>

          <el-button
            type="primary"
            class="submit"
            :loading="loading"
            @click="handleRegister"
          >
            注 册
          </el-button>
        </el-form>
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

/* 右侧表单区 */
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
  margin: 0 0 24px;
  font-size: 13px;
  color: var(--wsw-muted);
}

.link {
  color: var(--wsw-primary);
  font-weight: 600;
}

.strength {
  display: flex;
  align-items: center;
  gap: 4px;
  width: 100%;
  margin-top: 6px;
}

.bar {
  flex: 1;
  height: 4px;
  background: #ebeef5;
  border-radius: 2px;
}

.bar.on {
  background: var(--wsw-primary);
}

.strength-text {
  font-size: 12px;
  color: var(--wsw-muted);
}

.agree {
  margin-bottom: 18px;
  font-size: 13px;
}

.submit {
  width: 100%;
  height: 44px;
  font-size: 15px;
  letter-spacing: 4px;
}

@media (max-width: 1120px) {
  .brand-panel {
    display: none;
  }

  .compact-brand {
    display: flex;
  }
}
</style>
