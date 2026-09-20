<template>
  <view class="login-page">
    <view class="login-box">
      <!-- 登录/注册切换（注册关闭时仅显示登录，不渲染注册 tab） -->
      <view class="tab-toggle">
        <view
          class="tab-btn"
          :class="{ active: isLogin }"
          @tap="onSwitchTab(true)"
        >
          登录
        </view>
        <view
          v-if="registerEnabled"
          class="tab-btn"
          :class="{ active: !isLogin }"
          @tap="onSwitchTab(false)"
        >
          注册
        </view>
      </view>

      <!-- 表单 -->
      <view class="form">
        <view class="field">
          <text class="field-label">用户名</text>
          <input
            class="field-input"
            v-model="form.username"
            placeholder="请输入用户名"
            placeholder-class="field-placeholder"
            aria-label="用户名"
          />
        </view>
        <view class="field">
          <text class="field-label">密码</text>
          <input
            class="field-input"
            v-model="form.password"
            password
            placeholder="请输入密码"
            placeholder-class="field-placeholder"
            aria-label="密码"
          />
        </view>
        <view v-if="isLogin" class="field">
          <text class="field-label">验证码</text>
          <input
            class="field-input"
            v-model="form.captchaCode"
            placeholder="请输入验证码"
            placeholder-class="field-placeholder"
            aria-label="验证码"
          />
          <view class="captcha-box">
            <image v-if="captchaImg" class="captcha-img" :src="captchaImg" mode="aspectFit" @tap="loadCaptcha" />
            <view v-else-if="captchaLoading" class="captcha-placeholder">加载中…</view>
            <view v-else class="captcha-placeholder" @tap="loadCaptcha">加载失败，点击重试</view>
          </view>
        </view>
        <view v-if="!isLogin" class="field">
          <text class="field-label">昵称</text>
          <input
            class="field-input"
            v-model="form.nickname"
            placeholder="选填昵称"
            placeholder-class="field-placeholder"
          />
        </view>
      </view>

      <!-- 提交 -->
      <button
        class="submit-btn"
        :disabled="submitting"
        :loading="submitting"
        @tap="onSubmit"
      >{{ submitting ? '提交中...' : isLogin ? '登录' : '注册' }}</button>

      <view v-if="isLogin && registerEnabled" class="switch-tip" @tap="onSwitchTab(false)">
        <text>还没有账号？去注册</text>
      </view>
      <view v-else-if="!isLogin" class="switch-tip" @tap="onSwitchTab(true)">
        <text>已有账号？去登录</text>
      </view>
    </view>
  </view>
</template>

<script>
import { useUserStore } from '@/store/user'
import { getCaptcha, getWebAuthnStatus } from '@/api/auth'
import { handleError } from '@/utils/error'
import { checkWebAuthnSupport } from '@/utils/webauthn'

export default {
  name: 'Login',
  data() {
    return {
      isLogin: true, // true 登录态 / false 注册态
      form: {
        username: '',
        password: '',
        nickname: '',
        captchaCode: '',
      },
      captchaUuid: '',
      captchaImg: '',
      captchaLoading: false,
      submitting: false,
    }
  },
  computed: {
    // 注册开关：生产缺省或非字符串 "true" 时关闭；开发缺省开启，显式 "false" 关闭
    registerEnabled() {
      if (import.meta.env.PROD) {
        return import.meta.env.VITE_REGISTER_ENABLED === 'true'
      }
      return import.meta.env.VITE_REGISTER_ENABLED !== 'false'
    },
  },
  methods: {
    onSwitchTab(isLogin) {
      // 防御性禁止切到注册（注册开关关闭时始终停留登录态）
      if (!isLogin && !this.registerEnabled) {
        this.isLogin = true
        return
      }
      this.isLogin = isLogin
    },
    async loadCaptcha() {
      this.captchaLoading = true
      try {
        const { uuid, imgBase64 } = await getCaptcha()
        this.captchaUuid = uuid
        this.captchaImg = imgBase64
        this.form.captchaCode = ''
      } catch (err) {
        this.captchaImg = ''
        handleError(err)
      } finally {
        this.captchaLoading = false
      }
    },
    validate() {
      if (!this.form.username || !this.form.username.trim()) {
        uni.showToast({ title: '请输入用户名', icon: 'none' })
        return false
      }
      if (!this.form.password) {
        uni.showToast({ title: '请输入密码', icon: 'none' })
        return false
      }
      if (this.isLogin && (!this.form.captchaCode || !this.form.captchaCode.trim())) {
        uni.showToast({ title: '请输入图形验证码', icon: 'none' })
        return false
      }
      return true
    },
    async onSubmit() {
      if (this.submitting) return
      if (!this.validate()) return
      this.submitting = true
      try {        if (this.isLogin) {
          await this.userStore.login({
            username: this.form.username.trim(),
            password: this.form.password,
            captchaUuid: this.captchaUuid,
            captchaCode: this.form.captchaCode.trim(),
          })
          uni.showToast({ title: '登录成功', icon: 'success' })
          setTimeout(() => {
            uni.reLaunch({ url: '/pages/bill/index' })
          }, 600)
          // 登录后幂等同步服务端主题（token+userInfo 已在 store，不重复 /auth/me）
          this.syncThemeAfterLogin()
          // 支持设备时才提示开启设备验证；拒绝不影响登录（token 只在内存）
          this.hintEnableWebAuthn()
        } else {
          await this.userStore.register({
            username: this.form.username.trim(),
            password: this.form.password,
            nickname: this.form.nickname.trim(),
          })
          // 注册成功后不自动登录：切到登录 tab，用户输入验证码登录
          uni.showToast({ title: '注册成功，请登录', icon: 'success' })
          this.onSwitchTab(true)
          this.loadCaptcha()
          return
        }
      } catch (err) {
        handleError(err)
      } finally {
        this.submitting = false
      }
    },
    // 登录成功后提示开启设备验证（支持才提示；拒绝不阻断）
    async hintEnableWebAuthn() {
      const { supported } = await checkWebAuthnSupport()
      if (!supported) return
      try {
        const st = await getWebAuthnStatus()
        if (st && st.enabled && !st.credentialEnabled) {
          uni.showModal({
            title: '开启设备验证？',
            content: '开启后可用本机指纹/面容/PIN 快速解锁，生物特征不上传服务器。',
            confirmText: '去开启',
            cancelText: '暂不',
            success: (res) => {
              if (res.confirm) {
                uni.navigateTo({ url: '/pages/security/index' })
              }
            },
          })
        }
      } catch (e) {
        // 静默：查询失败不影响登录
      }
    },
    // 复用 App 全局方法：登录写入 token+userInfo 后幂等同步服务端主题
    syncThemeAfterLogin() {
      const app = getApp()
      if (app && typeof app.syncThemeAfterLogin === 'function') {
        app.syncThemeAfterLogin()
      }
    },
  },
  created() {
    this.userStore = useUserStore()
    this.loadCaptcha()
  },
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40rpx;
  background: var(--bg);
}

.login-box {
  width: 100%;
  background: var(--surface);
  border-radius: 16rpx;
  padding: 40rpx 30rpx;
}

/* 登录/注册切换 */
.tab-toggle {
  display: flex;
  background: var(--bg);
  border-radius: 12rpx;
  padding: 8rpx;
  margin-bottom: 32rpx;
}

.tab-btn {
  flex: 1;
  text-align: center;
  padding: 18rpx 0;
  font-size: 30rpx;
  color: var(--text-secondary);
  border-radius: 8rpx;
}

.tab-btn.active {
  background: var(--surface);
  color: var(--color-primary-500);
  font-weight: bold;
}

/* 字段 */
.field {
  display: flex;
  align-items: center;
  padding: 26rpx 0;
  border-bottom: 1rpx solid var(--border);
}

.field-label {
  width: 140rpx;
  font-size: 30rpx;
  color: var(--text-primary);
}

.field-input {
  flex: 1;
  font-size: 30rpx;
  color: var(--text-primary);
}

.field-placeholder {
  color: var(--text-secondary);
}

.captcha-img {
  width: 180rpx;
  height: 64rpx;
  border-radius: 8rpx;
  margin-left: 16rpx;
  flex-shrink: 0;
}

.captcha-box {
  margin-left: 16rpx;
  flex-shrink: 0;
}

.captcha-placeholder {
  width: 180rpx;
  height: 64rpx;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--bg);
  border-radius: 8rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
}

/* 提交 */
.submit-btn {
  margin-top: 48rpx;
  padding: 28rpx 0;
  text-align: center;
  background: var(--color-primary-500);
  border-radius: 12rpx;
  color: var(--text-inverse);
  font-size: 32rpx;
  font-weight: bold;
  line-height: 1.4;
  border: none;
}

.submit-btn::after {
  border: none;
}

.submit-btn[disabled] {
  background: var(--color-primary-500);
  color: var(--text-inverse);
  opacity: 0.5;
}

.switch-tip {
  margin-top: 24rpx;
  text-align: center;
  font-size: 26rpx;
  color: var(--color-primary-500);
}
</style>