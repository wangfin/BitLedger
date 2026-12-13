<template>
  <view class="security-page">
    <!-- 宽屏普通浏览器复用固定左栏；安全与登录归「我的」，切换只跳原有 tab -->
    <desktop-tab-nav active="mine" />
    <view class="security-card">
      <view class="security-row">
        <category-icon bare :icon="'zhinengshebei'" :name="'设备验证'" size="40rpx"/>
        <view class="security-row-main">
          <view class="security-row-title">生物识别或设备验证</view>
          <view class="security-row-desc">{{ statusDesc }}</view>
        </view>
        <view class="status-badge" :class="statusClass">{{ statusText }}</view>
      </view>

      <view class="privacy-note">
        生物特征与私钥保存在本机，不会上传服务器；服务器仅保存公钥与设备标识。
      </view>

      <!-- 状态 1：账号未开启设备验证（状态未知/加载失败时禁用按钮，避免对未知状态发起注册） -->
      <button
        v-if="!credentialEnabled"
        class="security-btn bl-press-scale"
        :disabled="busy || !enabled || statusLoading || statusLoadFailed"
        :loading="busy"
        @tap="onEnable" hover-class="button-hover bl-press-touch"
      >开启设备验证</button>

      <!-- 状态 2：账号已开启但本机未信任（最长 30 天） -->
      <template v-else-if="!deviceSessionActive">
        <view class="trust-tip">账号已开启设备验证，但本机尚未信任。信任后本机最长 30 天内可用指纹/面容/PIN 快速解锁。</view>
        <button
          class="security-btn bl-press-scale"
          :disabled="busy"
          :loading="busy"
          @tap="onReTrust" hover-class="button-hover bl-press-touch"
        >信任此设备</button>
      </template>

      <!-- 状态 3：本机已信任 -->
      <template v-else>
        <view class="trust-tip success">本机已信任，最长 30 天内可用指纹/面容/PIN 快速解锁。</view>
        <button
          class="security-btn bl-press-scale"
          :disabled="busy"
          :loading="busy"
          @tap="onReTrust" hover-class="button-hover bl-press-touch"
        >重新信任此设备</button>
      </template>

      <button
        v-if="credentialEnabled"
        class="security-btn danger bl-press-fade"
        :disabled="busy"
        :loading="busy"
        @tap="onDisable" hover-class="button-hover bl-press-touch"
      >关闭设备验证</button>

      <!-- 状态检查三态：加载中 / 加载失败可重试 / 服务端真实未启用，避免失败被误报为“服务端未启用” -->
      <view v-if="statusLoading" class="error-text status-info">正在检查设备验证状态…</view>
      <view v-else-if="statusLoadFailed" class="error-text status-info bl-press-fade" @tap="loadStatus" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">设备验证状态加载失败，点击重试</view>
      <view v-else-if="statusLoaded && !enabled" class="error-text">服务端未启用设备验证功能</view>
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
        class="security-btn bl-press-scale"
        :disabled="pwdBusy"
        :loading="pwdBusy"
        @tap="onChangePassword" hover-class="button-hover bl-press-touch"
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
import DesktopTabNav from '@/components/DesktopTabNav.vue'
import { getAuthToken, getSessionGeneration, readSharedAuthEpoch, isQualificationCurrent } from '@/utils/authToken'

export default {
  name: 'SecurityIndex',
  components: { CategoryIcon, DesktopTabNav },
  data() {
    return {
      enabled: false,
      credentialEnabled: false,
      deviceSessionActive: false,
      // 状态请求三态：加载中 / 加载失败(可重试) / 服务端真实 enabled=false，避免失败混为“服务端未启用”
      statusLoading: false,
      statusLoadFailed: false,
      statusLoaded: false,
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
      if (!this.credentialEnabled) return 'off'
      return this.deviceSessionActive ? 'on' : 'warn'
    },
    statusText() {
      if (!this.credentialEnabled) return '未开启'
      return this.deviceSessionActive ? '本机已信任' : '本机未信任'
    },
    statusDesc() {
      if (!this.credentialEnabled) return '尚未开启设备验证'
      return this.deviceSessionActive ? '本机已信任，最长 30 天可快速解锁' : '账号已开启，本机尚未信任'
    },
  },
  onShow() {
    this.loadStatus()
  },
  methods: {
    async loadStatus() {
      // 防重复：onShow 与“点击重试”同时触发时不叠加请求
      if (this.statusLoading) return
      this.statusLoading = true
      this.statusLoadFailed = false
      try {
        const st = await getWebAuthnStatus()
        this.enabled = !!st.enabled
        this.credentialEnabled = !!st.credentialEnabled
        this.deviceSessionActive = !!st.deviceSessionActive
        this.statusLoaded = true
      } catch (e) {
        // 状态请求失败：保持未知态（按钮禁用），由 statusLoadFailed 显示“加载失败，点击重试”，
        // 不再误显示“服务端未启用设备验证功能”。
        this.enabled = false
        this.credentialEnabled = false
        this.deviceSessionActive = false
        this.statusLoadFailed = true
        handleError(e)
      } finally {
        this.statusLoading = false
      }
    },
    async onEnable() {
      // 入口防重复：一次只允许一套注册流程（重复点击不发第二套 challenge）
      if (this.busy) return
      // 状态未就绪/加载失败/服务端确实未开启时，不允许发起注册
      if (this.statusLoading || this.statusLoadFailed || !this.enabled) {
        this.errorText = this.statusLoadFailed
          ? '设备验证状态加载失败，请先重试状态检查'
          : '服务端未启用设备验证功能'
        return
      }
      // 点击立即进入 loading（含基础能力检查期间的加载反馈）
      this.busy = true
      this.errorText = ''
      // 捕获本次操作所属的登录会话资格：verify 成功后仅当仍是同一会话才更新 UI，
      // 避免认证成功后跨会话切换时的迟到结果覆盖当前页面状态。
      const expectedToken = getAuthToken()
      const generation = getSessionGeneration()
      const epoch = readSharedAuthEpoch()
      try {
        // 快速基础检查（probePlatform=false）：只做安全上下文/PublicKeyCredential/navigator.credentials API
        // 检查，跳过 isUserVerifyingPlatformAuthenticatorAvailable 这一 advisory 能力探测（部分浏览器可能
        // 永不 resolve，但 navigator.credentials.create 本身可用）。跳过探测不代表系统身份验证成功：
        // 注册仍以 native create 成功 + 服务端 registerVerify 验签通过为准。后端 options 仍 platform +
        // UV required，由服务端保证，这里不放宽任何校验。
        const probe = await checkWebAuthnSupport({ probePlatform: false })
        if (!probe.supported) {
          this.errorText = probe.reason || '当前环境不支持设备验证'
          return
        }
        const opts = await registerWebAuthnOptions()
        const options = JSON.parse(opts.optionsJson)
        const credentialJson = await createCredential(options)
        await registerWebAuthnVerify(credentialJson)
        // 服务端 registerVerify 业务成功即已下发 HttpOnly 可信设备 Cookie；响应体不含新 JWT，
        // 不要求、不读取也不替换令牌，只在此处做纯读取的会话资格校验。
        if (getAuthToken() !== expectedToken || !isQualificationCurrent({ gen: generation, epoch })) return
        uni.showToast({ title: '设备验证已开启', icon: 'success' })
        // 注册成功即建立可信设备会话（Cookie 已下发）：即时更新为已信任态
        this.credentialEnabled = true
        this.deviceSessionActive = true
      } catch (err) {
        // 只分类 DOMException.name 与受控后端 msg；不展示 challenge、credential 正文、token、cookie、完整异常对象
        const text = this.formatWebAuthnError(err, '开启失败，请重试')
        // 迟到失败只呈现给原会话，不污染已切换的会话页面
        if (text && getAuthToken() === expectedToken && isQualificationCurrent({ gen: generation, epoch })) {
          this.errorText = text
        }
      } finally {
        this.busy = false
      }
    },
    async onReTrust() {
      this.busy = true
      this.errorText = ''
      // 同 onEnable：捕获本次操作所属会话资格，成功后仅纯读取校验，不要求/替换令牌
      const expectedToken = getAuthToken()
      const generation = getSessionGeneration()
      const epoch = readSharedAuthEpoch()
      try {
        const opts = await trustWebAuthnOptions()
        const options = JSON.parse(opts.optionsJson)
        const credentialJson = await getCredential(options)
        await trustWebAuthnVerify(credentialJson)
        // 服务端 trustVerify 业务成功即已下发新的 HttpOnly 可信设备 Cookie；响应体不含新 JWT
        if (getAuthToken() !== expectedToken || !isQualificationCurrent({ gen: generation, epoch })) return
        uni.showToast({ title: '已重新信任此设备', icon: 'success' })
        // 重新信任成功即建立新的可信设备会话（Cookie 已下发）：即时更新为已信任态
        this.deviceSessionActive = true
      } catch (err) {
        // 同节点共享的 WebAuthn 错误文案映射（用户取消 → 空串，不留错误）
        const text = this.formatWebAuthnError(err, '重新信任失败，请重试')
        // 迟到失败只呈现给原会话，不污染已切换的会话页面
        if (text && getAuthToken() === expectedToken && isQualificationCurrent({ gen: generation, epoch })) {
          this.errorText = text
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
            // 关闭后凭据与全部会话被撤销、Cookie 被清：同步清空本机信任态
            this.credentialEnabled = false
            this.deviceSessionActive = false
          } catch (err) {
            // 同节点共享的 WebAuthn 错误文案映射（用户取消 → 空串，不留错误）
            const text = this.formatWebAuthnError(err, '关闭失败，请重试')
            if (text) this.errorText = text
          } finally {
            this.busy = false
          }
        },
      })
    },
    // 将 WebAuthn/DOMException 错误映射为可理解文案；用户主动取消返回空串（不留错误）
    // 安全：只读取 err.name / err.msg（受控后端文案），绝不展示 challenge、credential 正文、token、cookie、完整异常对象
    formatWebAuthnError(err, fallback) {
      if (err && err.name === 'NotAllowedError') return '已取消或未获授权，请重试'
      if (err && err.name === 'SecurityError') return '安全上下文校验失败，请使用 HTTPS 或支持的浏览器'
      if (err && err.name === 'NotSupportedError') return '当前浏览器不支持该设备验证方式'
      if (err && err.name === 'AbortError') return '设备验证已中止，请重试'
      if (err && err.name === 'InvalidStateError') return '本机已存在同名凭据，请先关闭设备验证后再开启'
      if (err && err.message === '已取消') return '' // 用户主动取消：不是成功信任，也不留错误
      if (err && err.msg) return err.msg // 后端业务错误文案（受控）
      return fallback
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
        // 立即清内存 JWT/标记抑制并回登录页（不留可恢复窗口）；logout 对重复登出/已撤销会话幂等
        const userStore = useUserStore()
        await userStore.logout()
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
.status-badge.warn {
  background: var(--color-warning-100);
  color: var(--color-warning-700);
}
.trust-tip {
  margin-top: 20rpx;
  font-size: 24rpx;
  color: var(--color-warning-700);
  background: var(--color-warning-100);
  border-radius: var(--radius-sm);
  padding: 16rpx 20rpx;
  line-height: 1.6;
}
.trust-tip.success {
  color: var(--color-success-600);
  background: var(--color-success-100);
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
/* 状态检查提示（加载中/加载失败可重试）：中性色，不按错误红显示 */
.status-info {
  color: var(--text-secondary);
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

/* #ifdef H5 */
/* 宽屏普通浏览器：仅修改密码卡片局部限宽居中；设备验证卡文案/布局/逻辑与解锁页保持原样。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .password-card {
    max-width: 720px;
    margin-left: auto;
    margin-right: auto;
    margin-top: 24px;
  }
}
/* #endif */

@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  /* PC 二级页字阶（2026-12-09） */

.security-row-title { font-size: var(--pc-font-card-title); }
.security-row-desc, .status-badge, .trust-tip, .privacy-note, .error-text, .privacy-item { font-size: var(--pc-font-caption); }
.privacy-title { font-size: var(--pc-font-secondary); }
.field-label, .field-input { font-size: var(--pc-font-body); }
}

/* 宽屏普通浏览器：复用 DesktopTabNav 固定左栏，仅让本页根节点右移出左栏。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html.bl-desktop-mode .security-page {
    padding-left: var(--bl-desktop-nav-width, 216px);
    box-sizing: border-box;
  }
}
</style>
