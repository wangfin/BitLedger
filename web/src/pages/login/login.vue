<template>
  <view class="login-page">
    <view class="login-box">
      <!-- PC 宽屏品牌：复用已上线应用图标与名称；移动/安装态保持原表单布局 -->
      <view class="login-brand">
        <image class="login-brand-logo" src="/icons/icon-192-20261125.png" mode="aspectFit" alt="BitLedger" />
        <view class="login-brand-name">BitLedger</view>
      </view>

      <!-- 登录/注册切换（注册关闭时仅显示登录，不渲染注册 tab） -->
      <view class="tab-toggle">
        <view
          class="tab-btn bl-press-fade"
          :class="{ active: isLogin }"
          @tap="onSwitchTab(true)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          登录
        </view>
        <view
          v-if="registerEnabled"
          class="tab-btn bl-press-fade"
          :class="{ active: !isLogin }"
          @tap="onSwitchTab(false)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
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
            <image v-if="captchaImg" class="captcha-img bl-press-fade" :src="captchaImg" mode="aspectFit" @tap="loadCaptcha" />
            <view v-else-if="captchaLoading" class="captcha-placeholder">加载中…</view>
            <view v-else class="captcha-placeholder bl-press-fade" @tap="loadCaptcha" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">加载失败，点击重试</view>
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
        class="submit-btn bl-press-scale"
        :disabled="submitting"
        :loading="submitting"
        @tap="onSubmit" hover-class="button-hover bl-press-touch"
      >{{ submitting ? '提交中...' : isLogin ? '登录' : '注册' }}</button>

      <!-- 当前浏览器缺少安全认证能力：fail-closed 提示（不静默降级） -->
      <view v-if="browserUnsupported" class="revoke-hint">
        当前浏览器不支持安全登录所需的跨标签互斥能力，已阻止不安全登录。请使用受支持的浏览器（如最新 Chrome/Edge/Safari）。
      </view>

      <!-- 服务端退出未完成：提供正确端点的重试（bypassGate、不依赖 Bearer、不恢复会话） -->
      <view v-if="pendingLogoutRetry" class="revoke-hint">本机已退出，服务器退出未完成</view>
      <button
        v-if="pendingLogoutRetry"
        class="retry-revoke-btn bl-press-fade"
        :loading="retryRevoking"
        @tap="onRetryPendingRevoke" hover-class="button-hover bl-press-touch"
      >重试服务器退出</button>

      <view v-if="isLogin && registerEnabled" class="switch-tip bl-press-fade" @tap="onSwitchTab(false)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text>还没有账号？去注册</text>
      </view>
      <view v-else-if="!isLogin" class="switch-tip bl-press-fade" @tap="onSwitchTab(true)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">
        <text>已有账号？去登录</text>
      </view>
    </view>
  </view>
</template>

<script>
import { useUserStore } from '@/store/user'
import { getCaptcha } from '@/api/auth'
import { handleError } from '@/utils/error'
import { getPendingRevoke } from '@/utils/authToken'
import { AUTH_LOCK_UNAVAILABLE } from '@/utils/request'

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
      pendingRevokeType: '',
      retryRevoking: false,
      browserUnsupported: false,
    }
  },
  computed: {
    pendingLogoutRetry() {
      return this.pendingRevokeType === 'logout'
    },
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
    async loadCaptcha(options = {}) {
      if (this.captchaLoading) return
      const silent = !!options.silent
      this.captchaLoading = true
      try {
        const { uuid, imgBase64 } = await getCaptcha()
        this.captchaUuid = uuid
        this.captchaImg = imgBase64
        this.form.captchaCode = ''
      } catch (err) {
        // 加载失败清空旧 uuid：避免用已消费/无效的 uuid 提交
        this.captchaUuid = ''
        this.captchaImg = ''
        // silent：登录失败后的静默刷新，不重复/覆盖登录失败自身的反馈
        if (!silent) {
          handleError(err)
        }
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
      try {
        if (this.isLogin) {
          const res = await this.userStore.login({
            username: this.form.username.trim(),
            password: this.form.password,
            captchaUuid: this.captchaUuid,
            captchaCode: this.form.captchaCode.trim(),
          })
          // 登录期间已发生退出/切换用户：本次 late 成功作废，不显示成功、不跳转（避免覆盖新会话）
          if (res && res.cancelled) {
            return
          }
          uni.showToast({ title: '登录成功', icon: 'success' })
          // 登录后幂等同步服务端主题（token+userInfo 已在 store，不重复 /auth/me）；
          // 同步完成后立即进入账单首页，不 await、不触发 WebAuthn 能力探测/status/modal。
          this.syncThemeAfterLogin()
          uni.reLaunch({ url: '/pages/bill/index' })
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
        // 当前浏览器缺少安全认证能力：明确 fail-closed 提示（不静默降级/不裸跑）
        if (err && err.code === AUTH_LOCK_UNAVAILABLE) {
          this.browserUnsupported = true
        }
        handleError(err)
        // 登录失败：本次验证码已被后端一次性消费（GETDEL），旧 uuid 不可重放。
        // 丢弃已用 uuid/输入/图片并静默取新码（保留用户名密码供直接重试）；
        // 刷新期间 submitting 仍为 true，按钮禁用阻止重复提交；
        // 刷新自身失败静默且清空旧 uuid，不覆盖上面的登录失败反馈。
        if (this.isLogin) {
          await this.refreshCaptchaAfterFailure()
        }
      } finally {
        this.submitting = false
      }
    },
    // 登录失败后刷新验证码：先丢弃已用 uuid/输入/图片，再取新码（静默，不重复 toast）
    async refreshCaptchaAfterFailure() {
      this.captchaUuid = ''
      this.captchaImg = ''
      this.form.captchaCode = ''
      await this.loadCaptcha({ silent: true })
    },
    // 复用 App 全局方法：登录写入 token+userInfo 后幂等同步服务端主题
    syncThemeAfterLogin() {
      const app = getApp()
      if (app && typeof app.syncThemeAfterLogin === 'function') {
        app.syncThemeAfterLogin()
      }
    },
    // 重试服务端退出（bypassGate、不依赖 Bearer、不恢复会话）；成功后清除待重试标记
    async onRetryPendingRevoke() {
      if (this.retryRevoking) return
      this.retryRevoking = true
      try {
        const r = await this.userStore.retryRevoke()
        this.pendingRevokeType = getPendingRevoke()
        if (r === 'done') {
          uni.showToast({ title: '服务器退出已完成', icon: 'none' })
        } else if (r === 'stale') {
          // 资格已失效（期间已有新认证）：不提示失败、不导航
        } else if (r === 'failed') {
          uni.showToast({ title: '服务器退出仍未完成，请稍后重试', icon: 'none' })
        }
      } finally {
        this.retryRevoking = false
      }
    },
  },
  onShow() {
    // 落地页刷新待重试退出类型（非凭据），用于展示可用的重试按钮
    this.pendingRevokeType = getPendingRevoke()
  },
  created() {
    this.userStore = useUserStore()
    this.loadCaptcha()
  },
}
</script>

<style scoped>
/* 默认（移动/安装态）不显示品牌头，保留原登录表单 */
.login-brand {
  display: none;
}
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

.revoke-hint {
  margin-top: 32rpx;
  font-size: 24rpx;
  color: var(--color-danger-500);
  background: var(--color-danger-100);
  border-radius: var(--radius-sm);
  padding: 14rpx 20rpx;
  text-align: center;
}

.retry-revoke-btn {
  margin-top: 20rpx;
  width: 100%;
  min-height: 80rpx;
  line-height: 80rpx;
  padding: 0;
  text-align: center;
  background: var(--surface);
  color: var(--color-primary-500);
  font-size: 28rpx;
  border: 1rpx solid var(--color-primary-500);
  border-radius: var(--radius-md);
}

.retry-revoke-btn::after {
  border: none;
}

/* #ifdef H5 */
/* 宽屏普通浏览器：登录表单居中限宽，不加侧栏/标语/注册入口，不改请求与登录逻辑。
   判定与 DesktopTabNav 一致（display-mode:browser + 精细指针 + >=1100px）；
   传统 iOS 主屏幕模式由 index.html 先行标记 bl-ios-standalone 否决。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .login-page {
    padding: 48px 24px;
    box-sizing: border-box;
    min-height: calc(100vh - 44px);
  }
  html:not(.bl-ios-standalone) .login-box {
    max-width: 420px;
    box-sizing: border-box;
    padding: 32px 28px;
    border-radius: 16px;
    box-shadow: var(--shadow-md);
  }
  html:not(.bl-ios-standalone) .login-brand {
    display: flex;
    align-items: center;
    justify-content: center;
    margin-bottom: 24px;
  }
  html:not(.bl-ios-standalone) .login-brand-logo {
    display: block;
    width: 44px;
    height: 44px;
    border-radius: 11px;
    margin-right: 12px;
  }
  html:not(.bl-ios-standalone) .login-brand-name {
    font-size: var(--pc-font-emphasis);
    font-weight: 700;
    letter-spacing: -0.01em;
    color: var(--text-primary);
  }
  html:not(.bl-ios-standalone) .tab-toggle {
    margin-bottom: 24px;
  }
  html:not(.bl-ios-standalone) .submit-btn {
    margin-top: 32px;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.login-brand-name { font-size: var(--pc-font-emphasis); }
.tab-btn, .field-label, .field-input { font-size: var(--pc-font-body); }
.captcha-placeholder, .revoke-hint { font-size: var(--pc-font-caption); }
.switch-tip { font-size: var(--pc-font-secondary); }
.retry-revoke-btn { font-size: var(--pc-font-body); }
}
</style>
