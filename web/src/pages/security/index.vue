<template>
  <view class="security-page">
    <view class="security-card">
      <view class="security-row">
        <category-icon bare :icon="'zhinengshebei'" :name="'设备验证'" size="40rpx"/>
        <view class="security-row-main">
          <view class="security-row-title">生物识别或设备验证</view>
          <view class="security-row-desc">使用本机平台的指纹、面容或 PIN 快速解锁</view>
        </view>
        <view class="status-badge" :class="statusClass">{{ statusText }}</view>
      </view>

      <view class="privacy-note">
        生物特征与私钥保存在本机，不会上传服务器；服务器仅保存公钥与设备标识。
      </view>

      <!-- 开启（注册） -->
      <button
        v-if="!credentialEnabled"
        class="security-btn"
        :disabled="busy || !enabled"
        :loading="busy"
        @tap="onEnable"
      >开启设备验证</button>

      <!-- 已开启：重新信任 + 关闭 -->
      <template v-else>
        <button
          class="security-btn"
          :disabled="busy"
          :loading="busy"
          @tap="onReTrust"
        >重新信任此设备</button>
        <button
          class="security-btn danger"
          :disabled="busy"
          :loading="busy"
          @tap="onDisable"
        >关闭设备验证</button>
      </template>

      <view v-if="!enabled" class="error-text">服务端未启用设备验证功能</view>
      <view v-if="errorText" class="error-text">{{ errorText }}</view>

      <view class="privacy-block">
        <view class="privacy-title">隐私说明</view>
        <view class="privacy-item">· 指纹、面容等生物特征仅存于本机系统，不上传服务器</view>
        <view class="privacy-item">· 服务器仅保存凭据公钥、设备 ID 与使用计数，用于验签与防重放</view>
        <view class="privacy-item">· 更换设备或清除浏览器数据后，需用密码重新登录并重新开启</view>
        <view class="privacy-item">· 关闭设备验证后，本机系统内的通行密钥需由系统设置手动删除</view>
      </view>
    </view>

    <!-- 修改密码 -->
    <view class="security-card password-card">
      <view class="security-row">
        <category-icon bare :icon="'zhinengshebei'" :name="'修改密码'" size="40rpx"/>
        <view class="security-row-main">
          <view class="security-row-title">修改登录密码</view>
          <view class="security-row-desc">修改后需重新登录，其他已信任设备将失效</view>
        </view>
      </view>

      <view class="password-form">
        <view class="field">
          <text class="field-label">旧密码</text>
          <input
            class="field-input"
            v-model="pwdForm.oldPassword"
            password
            placeholder="请输入旧密码"
            placeholder-class="field-placeholder"
            aria-label="旧密码"
          />
        </view>
        <view class="field">
          <text class="field-label">新密码</text>
          <input
            class="field-input"
            v-model="pwdForm.newPassword"
            password
            placeholder="6-64 位新密码"
            placeholder-class="field-placeholder"
            aria-label="新密码"
          />
        </view>
        <view class="field">
          <text class="field-label">确认密码</text>
          <input
            class="field-input"
            v-model="pwdForm.confirmPassword"
            password
            placeholder="再次输入新密码"
            placeholder-class="field-placeholder"
            aria-label="确认密码"
          />
        </view>
      </view>

      <button
        class="security-btn"
        :disabled="pwdBusy"
        :loading="pwdBusy"
        @tap="onChangePassword"
      >{{ pwdBusy ? '提交中...' : '确认修改密码' }}</button>

      <view v-if="pwdErrorText" class="error-text">{{ pwdErrorText }}</view>
    </view>
  </view>
</template>

<script>
import CategoryIcon from '@/components/CategoryIcon.vue'
import {
  getWebAuthnStatus,
  registerWebAuthnOptions,
  registerWebAuthnVerify,
  trustWebAuthnOptions,
  trustWebAuthnVerify,
  disableWebAuthnOptions,
  disableWebAuthnVerify,
  changePassword,
} from '@/api/auth'
import { useUserStore } from '@/store/user'
import { checkWebAuthnSupport, createCredential, getCredential } from '@/utils/webauthn'
import { handleError } from '@/utils/error'

export default {
  name: 'SecurityIndex',
  components: { CategoryIcon },
  data() {
    return {
      enabled: false,
      credentialEnabled: false,
      deviceSessionActive: false,
      busy: false,
      errorText: '',
      pwdForm: {
        oldPassword: '',
        newPassword: '',
        confirmPassword: '',
      },
      pwdBusy: false,
      pwdErrorText: '',
    }
  },
  computed: {
    statusClass() {
      return this.credentialEnabled ? 'on' : 'off'
    },
    statusText() {
      return this.credentialEnabled ? '已开启' : '未开启'
    },
  },
  onShow() {
    this.loadStatus()
  },
  methods: {
    async loadStatus() {
      try {
        const st = await getWebAuthnStatus()
        this.enabled = !!st.enabled
        this.credentialEnabled = !!st.credentialEnabled
        this.deviceSessionActive = !!st.deviceSessionActive
      } catch (e) {
        handleError(e)
      }
    },
    async onEnable() {
      const { supported, reason } = await checkWebAuthnSupport()
      if (!supported) {
        this.errorText = reason || '当前环境不支持设备验证'
        return
      }
      this.busy = true
      this.errorText = ''
      try {
        const opts = await registerWebAuthnOptions()
        const options = JSON.parse(opts.optionsJson)
        const credentialJson = await createCredential(options)
        await registerWebAuthnVerify(credentialJson)
        uni.showToast({ title: '设备验证已开启', icon: 'success' })
        this.credentialEnabled = true
      } catch (err) {
        if (err && (err.message === '已取消')) {
          // 用户取消，留在当前页
        } else {
          this.errorText = (err && err.msg) || '开启失败，请重试'
        }
      } finally {
        this.busy = false
      }
    },
    async onReTrust() {
      this.busy = true
      this.errorText = ''
      try {
        const opts = await trustWebAuthnOptions()
        const options = JSON.parse(opts.optionsJson)
        const credentialJson = await getCredential(options)
        await trustWebAuthnVerify(credentialJson)
        uni.showToast({ title: '已重新信任此设备', icon: 'success' })
      } catch (err) {
        if (err && err.message === '已取消') {
          // 用户取消
        } else {
          this.errorText = (err && err.msg) || '重新信任失败，请重试'
        }
      } finally {
        this.busy = false
      }
    },
    async onDisable() {
      uni.showModal({
        title: '关闭设备验证',
        content: '关闭后本机将不再支持快速解锁，需使用密码登录；系统内的通行密钥需自行删除。确定关闭吗？',
        success: async (res) => {
          if (!res.confirm) return
          this.busy = true
          this.errorText = ''
          try {
            const opts = await disableWebAuthnOptions()
            const options = JSON.parse(opts.optionsJson)
            const credentialJson = await getCredential(options)
            await disableWebAuthnVerify(credentialJson)
            uni.showToast({ title: '设备验证已关闭', icon: 'success' })
            this.credentialEnabled = false
          } catch (err) {
            if (err && err.message === '已取消') {
              // 用户取消
            } else {
              this.errorText = (err && err.msg) || '关闭失败，请重试'
            }
          } finally {
            this.busy = false
          }
        },
      })
    },
    validatePasswordForm() {
      if (!this.pwdForm.oldPassword) {
        this.pwdErrorText = '请输入旧密码'
        return false
      }
      if (!this.pwdForm.newPassword) {
        this.pwdErrorText = '请输入新密码'
        return false
      }
      if (this.pwdForm.newPassword.length < 6 || this.pwdForm.newPassword.length > 64) {
        this.pwdErrorText = '新密码长度须在 6 到 64 个字符之间'
        return false
      }
      if (!this.pwdForm.confirmPassword) {
        this.pwdErrorText = '请再次输入新密码'
        return false
      }
      if (this.pwdForm.newPassword !== this.pwdForm.confirmPassword) {
        this.pwdErrorText = '两次输入的新密码不一致'
        return false
      }
      return true
    },
    async onChangePassword() {
      if (this.pwdBusy) return
      this.pwdErrorText = ''
      if (!this.validatePasswordForm()) return
      this.pwdBusy = true
      try {
        await changePassword({
          oldPassword: this.pwdForm.oldPassword,
          newPassword: this.pwdForm.newPassword,
          confirmPassword: this.pwdForm.confirmPassword,
        })
        uni.showToast({ title: '密码修改成功，请重新登录', icon: 'success' })
        // 清内存 JWT 等并回登录页；logout 对重复登出/已撤销会话幂等
        const userStore = useUserStore()
        setTimeout(() => userStore.logout(), 600)
      } catch (err) {
        this.pwdErrorText = (err && err.msg) || '修改失败，请重试'
      } finally {
        this.pwdBusy = false
      }
    },
  },
}
</script>

<style scoped>
.security-page {
  min-height: 100vh;
  padding: 30rpx;
  background: var(--bg);
}
.security-card {
  background: var(--surface);
  border-radius: var(--radius-lg);
  padding: 32rpx;
}
.security-row {
  display: flex;
  align-items: center;
  gap: 20rpx;
}
.security-row-main {
  flex: 1;
}
.security-row-title {
  font-size: 30rpx;
  font-weight: 600;
  color: var(--text-primary);
}
.security-row-desc {
  margin-top: 6rpx;
  font-size: 24rpx;
  color: var(--text-tertiary);
}
.status-badge {
  font-size: 22rpx;
  padding: 6rpx 20rpx;
  border-radius: var(--radius-full);
}
.status-badge.on {
  background: var(--color-success-100);
  color: var(--color-success-600);
}
.status-badge.off {
  background: var(--color-secondary-100);
  color: var(--text-secondary);
}
.privacy-note {
  margin-top: 20rpx;
  font-size: 22rpx;
  color: var(--text-tertiary);
  background: var(--color-primary-50);
  border-radius: var(--radius-sm);
  padding: 16rpx 20rpx;
  line-height: 1.6;
}
.security-btn {
  margin-top: 28rpx;
  width: 100%;
  min-height: 92rpx;
  line-height: 92rpx;
  padding: 0;
  text-align: center;
  background: var(--color-primary-500);
  color: var(--text-inverse);
  font-size: 32rpx;
  font-weight: bold;
  border: none;
  border-radius: var(--radius-md);
}
.security-btn::after {
  border: none;
}
.security-btn.danger {
  background: var(--color-danger-500);
}
.security-btn[disabled] {
  opacity: 0.5;
}
.error-text {
  margin-top: 20rpx;
  font-size: 24rpx;
  color: var(--color-danger-500);
  line-height: 1.6;
}
.privacy-block {
  margin-top: 32rpx;
  border-top: 1rpx solid var(--border);
  padding-top: 24rpx;
}
.privacy-title {
  font-size: 26rpx;
  font-weight: 600;
  color: var(--text-primary);
  margin-bottom: 12rpx;
}
.privacy-item {
  font-size: 24rpx;
  color: var(--text-tertiary);
  line-height: 1.8;
}
/* 修改密码卡片 */
.password-card {
  margin-top: 30rpx;
}
.password-form {
  margin-top: 12rpx;
}
.field {
  display: flex;
  align-items: center;
  padding: 22rpx 0;
  border-bottom: 1rpx solid var(--border);
}
.field-label {
  width: 140rpx;
  font-size: 28rpx;
  color: var(--text-primary);
}
.field-input {
  flex: 1;
  font-size: 28rpx;
  color: var(--text-primary);
}
.field-placeholder {
  color: var(--text-tertiary);
}
</style>
