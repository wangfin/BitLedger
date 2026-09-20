<template>
  <view class="unlock-page">
    <view class="unlock-box">
      <!-- 图标 -->
      <view class="unlock-icon">
        <category-icon bare :icon="'zhinengshebei'" :name="'设备验证'" size="56rpx"/>
      </view>
      <view class="unlock-title">{{ title }}</view>
      <view class="unlock-sub">{{ subtitle }}</view>

      <!-- 主按钮 -->
      <button
        class="unlock-btn"
        :disabled="busy || !available"
        :loading="busy"
        @tap="onUnlock"
      >{{ btnText }}</button>

      <!-- 无 session / 不支持 / 失败时提供密码登录 -->
      <view class="fallback-row">
        <text class="fallback-link" @tap="goPasswordLogin">使用密码登录</text>
      </view>

      <view class="privacy-tip">设备验证仅本机使用，生物特征与私钥不上传服务器</view>
    </view>
  </view>
</template>

<script>
import CategoryIcon from '@/components/CategoryIcon.vue'
import { unlockWebAuthnOptions, unlockWebAuthnVerify } from '@/api/auth'
import { checkWebAuthnSupport, getCredential } from '@/utils/webauthn'
import { useUserStore } from '@/store/user'
import { handleError } from '@/utils/error'

export default {
  name: 'UnlockIndex',
  components: { CategoryIcon },
  data() {
    return {
      busy: false,
      available: true,
      reason: '',
    }
  },
  computed: {
    title() {
      if (!this.available) return '设备验证不可用'
      return '验证设备后继续'
    },
    subtitle() {
      if (!this.available) return this.reason || '当前环境无法使用设备验证'
      return '使用本机已信任的设备完成验证'
    },
    btnText() {
      if (!this.available) return '使用密码登录'
      return this.busy ? '验证中…' : '开始验证'
    },
  },
  onShow() {
    this.checkSupport()
  },
  methods: {
    async checkSupport() {
      const { supported, reason } = await checkWebAuthnSupport()
      this.available = supported
      this.reason = reason
    },
    async onUnlock() {
      if (!this.available) {
        this.goPasswordLogin()
        return
      }
      if (this.busy) return
      this.busy = true
      try {
        const opts = await unlockWebAuthnOptions()
        const options = JSON.parse(opts.optionsJson)
        const credentialJson = await getCredential(options)
        const result = await unlockWebAuthnVerify(credentialJson)
        // 恢复会话：写入内存 JWT + 用户信息，并加载新账本；成功后同步主题再进入首页
        // （不直接 setAuthToken：统一走 userStore.restoreSession）
        if (result && result.token) {
          await useUserStore().restoreSession(result.token)
          // 恢复用户与新账本后再幂等同步服务端主题（userInfo 已在 store，不重复 /auth/me）
          const app = getApp()
          if (app && typeof app.syncThemeAfterLogin === 'function') {
            app.syncThemeAfterLogin()
          }
          uni.reLaunch({ url: '/pages/bill/index' })
          return
        }
        throw new Error('验证结果无效')
      } catch (err) {
        // 用户取消：留在锁屏，不算服务端失败
        if (err && (err.message === '已取消' || err.code === 401)) {
          // 留在锁屏
        } else {
          handleError(err)
        }
      } finally {
        this.busy = false
      }
    },
    goPasswordLogin() {
      uni.reLaunch({ url: '/pages/login/login' })
    },
  },
}
</script>

<style scoped>
.unlock-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40rpx;
  background: var(--bg);
}
.unlock-box {
  width: 100%;
  max-width: 560rpx;
  background: var(--surface);
  border-radius: var(--radius-lg);
  padding: 60rpx 40rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}
.unlock-icon {
  width: 120rpx;
  height: 120rpx;
  border-radius: 50%;
  background: var(--color-primary-100);
  color: var(--color-primary-600);
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 28rpx;
}
.unlock-title {
  font-size: 36rpx;
  font-weight: 600;
  color: var(--text-primary);
}
.unlock-sub {
  margin-top: 12rpx;
  font-size: 26rpx;
  color: var(--text-tertiary);
  line-height: 1.6;
}
.unlock-btn {
  margin-top: 48rpx;
  width: 100%;
  min-height: 88rpx;
  line-height: 88rpx;
  padding: 0;
  text-align: center;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 32rpx;
  font-weight: bold;
  border: none;
  border-radius: var(--radius-md);
}
.unlock-btn::after {
  border: none;
}
.unlock-btn[disabled] {
  opacity: 0.5;
}
.fallback-row {
  margin-top: 32rpx;
}
.fallback-link {
  font-size: 28rpx;
  color: var(--color-primary-500);
  padding: 16rpx 24rpx;
}
.privacy-tip {
  margin-top: 40rpx;
  font-size: 22rpx;
  color: var(--text-placeholder);
}
</style>
