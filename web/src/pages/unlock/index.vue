<template>
  <view class="unlock-page">
    <view class="unlock-box">
      <!-- PC 宽屏：产品品牌 + 密码优先；移动/安装态继续使用原设备验证布局 -->
      <view class="unlock-brand pc-only">
        <image class="unlock-brand-logo" src="/icons/icon-192-20261125.png" mode="aspectFit" alt="BitLedger" />
        <view class="unlock-brand-name">BitLedger</view>
      </view>

      <!-- 图标（移动/安装态） -->
      <view class="unlock-icon mobile-only">
        <category-icon bare :icon="'zhinengshebei'" :name="'设备验证'" size="56rpx"/>
      </view>
      <view class="unlock-title mobile-only">{{ title }}</view>
      <view class="unlock-sub mobile-only">{{ subtitle }}</view>

      <!-- PC 宽屏标题：不宣称已信任，也不把设备能力当作唯一入口 -->
      <view class="unlock-title pc-only">欢迎使用 BitLedger</view>
      <view class="unlock-sub pc-only">登录后继续管理你的账本</view>

      <!-- 失败/未信任反馈：可理解、可重试，突出密码登录 -->
      <view v-if="hint" class="unlock-hint">{{ hint }}</view>
      <view v-if="!lockSupported" class="unlock-hint">此环境不支持自动恢复，刷新后需密码或设备验证</view>

      <!-- 登录恢复暂时失败（网络/服务暂不可用）：明确可重试，恢复 Cookie 仍保留 -->
      <view v-if="restoreUnavailable" class="unlock-hint">
        登录恢复暂时失败（网络或服务暂不可用），恢复凭据仍保留
      </view>
      <button
        v-if="restoreUnavailable"
        class="unlock-btn bl-press-fade"
        :loading="retrying"
        @tap="onRetryRestore" hover-class="button-hover bl-press-touch"
      >重试登录恢复</button>

      <!-- 服务端锁定未完成：提供正确端点的重试（不恢复任何会话） -->
      <view v-if="pendingLockRetry" class="unlock-hint">服务器锁定未完成，可重试</view>
      <button
        v-if="pendingLockRetry"
        class="unlock-btn bl-press-fade"
        :loading="retryRevoking"
        @tap="onRetryPendingRevoke" hover-class="button-hover bl-press-touch"
      >重试服务器锁定</button>

      <!-- PC 宽屏：密码是明确主按钮；设备验证仅在能力探测完成且可用时作为次要入口 -->
      <view class="pc-actions pc-only">
        <button
          class="unlock-btn unlock-btn-primary bl-press-scale"
          @tap="goPasswordLogin" hover-class="button-hover bl-press-touch"
        >使用密码登录</button>
        <button
          v-if="supportChecked && available"
          class="unlock-btn unlock-btn-secondary bl-press-fade"
          :disabled="busy"
          :loading="busy"
          @tap="onUnlock" hover-class="button-hover bl-press-touch"
        >使用设备验证</button>
        <view v-if="supportChecked && available" class="unlock-device-note">仅已信任的本机可用</view>
        <view v-else-if="supportChecked" class="unlock-device-note">未检测到可用的设备验证，可直接使用密码登录</view>
      </view>

      <!-- 主按钮（移动/安装态）：仅在 WebAuthn 可用且点击时触发系统面板，不自动弹出 -->
      <button
        class="unlock-btn bl-press-scale mobile-only"
        :disabled="busy || !available"
        :loading="busy"
        @tap="onUnlock" hover-class="button-hover bl-press-touch"
      >{{ btnText }}</button>

      <!-- 无 session / 不支持 / 失败时提供密码登录（移动/安装态） -->
      <view class="fallback-row mobile-only">
        <text class="fallback-link bl-press-fade" @tap="goPasswordLogin" v-bl-press-text>使用密码登录</text>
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
import { getSessionGeneration, bumpSessionGeneration, getPendingRevoke, isQualificationCurrent, readSharedAuthEpoch } from '@/utils/authToken'
import { isAuthLockSupported } from '@/utils/request'

/**
 * 原捕获的共享代际是否仍当前（其他标签新认证/退出意图会推进共享代际 → 旧面板断言/verify 应作废）
 * @param {{ok:Boolean, value:Number}|null} cap
 * @returns {Boolean}
 */
function isOriginalSharedEpochCurrent(cap) {
  if (!cap || !cap.ok) return false
  const now = readSharedAuthEpoch()
  return now.ok && now.value === cap.value
}

export default {
  name: 'UnlockIndex',
  components: { CategoryIcon },
  data() {
    return {
      busy: false,
      available: true,
      // 纯 UI：能力探测完成前不渲染设备验证入口；不改变 available 默认值与判定
      supportChecked: false,
      reason: '',
      hint: '',
      retrying: false,
      retryRevoking: false,
      pendingRevokeType: '',
    }
  },
  computed: {
    // 直接读取 store 响应式状态（不再快照冻结；恢复中途转为 unavailable 时按钮可即时出现）
    restoreUnavailable() {
      return useUserStore().restoreStatus === 'unavailable'
    },
    lockSupported() { return !!isAuthLockSupported() },
    pendingLockRetry() {
      return this.pendingRevokeType === 'lock'
    },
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
    // 恢复状态直接由 computed 读取 store（响应式），此处仅刷新待重试锁定类型 + 探测设备能力
    this.pendingRevokeType = getPendingRevoke()
    this.checkSupport()
  },
  methods: {
    // 重试登录恢复：重新执行 Cookie 恢复链；成功进入首页，仍失败保持可重试提示
    async onRetryRestore() {
      if (this.retrying) return
      this.retrying = true
      this.hint = ''
      try {
        const status = await useUserStore().retryRestore()
        if (status === 'ready') {
          const app = getApp()
          if (app && typeof app.syncThemeAfterLogin === 'function') {
            app.syncThemeAfterLogin()
          }
          uni.reLaunch({ url: '/pages/bill/index' })
        } else if (status === 'no-session') {
          this.hint = '未找到可恢复的登录会话，请使用密码登录'
        } else {
          this.hint = '登录恢复仍未完成，请稍后重试或使用密码登录'
        }
      } finally {
        this.retrying = false
      }
    },
    async checkSupport() {
      this.supportChecked = false
      const { supported, reason } = await checkWebAuthnSupport()
      this.available = supported
      this.reason = reason
      if (supported) {
        // 冷启动/无可信设备场景：明确告知「此设备尚未信任或信任已过期」，不泄露安全细节
        this.hint = ''
      }
      // 仅标记探测完成，供 PC 次要入口展示；不推断设备是否已信任
      this.supportChecked = true
    },
    async onUnlock() {
      if (!this.available) {
        this.goPasswordLogin()
        return
      }
      if (this.busy) return
      this.busy = true
      this.hint = ''
      // 起点捕获代际：任何 await（系统面板选项/断言/verify）期间若已发生新认证/切账号/跳密码登录，
      // 旧 A 的 native 断言结果一律作废，绝不 completeFreshAuth/写内存/跳转（防旧 A 覆盖新 B）
      const startGen = getSessionGeneration()
      // 捕获「原」共享资格：options/系统面板/verify 期间若其他标签已新认证（推进共享代际），
      // 旧的本地断言与 verify 一律作废，绝不重新用 B 的新代际认领旧 A 的结果。
      const startEpoch = readSharedAuthEpoch()
      try {
        const opts = await unlockWebAuthnOptions()
        if (startGen !== getSessionGeneration() || !isOriginalSharedEpochCurrent(startEpoch)) return
        const options = JSON.parse(opts.optionsJson)
        const credentialJson = await getCredential(options)
        if (startGen !== getSessionGeneration() || !isOriginalSharedEpochCurrent(startEpoch)) return
        // 捕获本次解锁认证自身发布的共享代际（其原有资格）
        let authEpoch = null
        const result = await unlockWebAuthnVerify(credentialJson, { onFreshQualification: (qf) => { authEpoch = qf.epoch } })
        if (startGen !== getSessionGeneration()) return
        if (!authEpoch) authEpoch = readSharedAuthEpoch()
        // 认证自身资格：其发布代际必须仍是当前权威代际（否则已被其他标签退出意图取代 → 作废，不提交/不清抑制/不导航）
        if (!isQualificationCurrent({ gen: startGen, epoch: authEpoch })) return
        // 恢复会话：写入内存 JWT + 用户信息，并加载新账本；成功后同步主题再进入首页
        // （不直接 setAuthToken：统一走 userStore.restoreSession）
        if (result && result.token) {
          // 真 WebAuthn 断言成功：完成一次全新认证（递增本标签代际），允许后续 Cookie 恢复
          useUserStore().completeFreshAuth()
          const gen = getSessionGeneration()
          await useUserStore().restoreSession(result.token, null, gen, authEpoch,
            { lock: result.lockRevokeProof, logout: result.logoutRevokeProof, device: result.deviceRevokeProof })
          if (gen !== getSessionGeneration() || !isQualificationCurrent({ gen, epoch: authEpoch })) return
          // 会话真正提交成功后才清除抑制与待重试标记
          useUserStore().commitFreshAuth()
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
        // 用户主动取消 / 系统超时：给可理解反馈并允许重试，不再把 API 401 当取消静默
        const nativeAbort = err && err.name && (err.name === 'NotAllowedError' || err.name === 'TimeoutError')
        if (err && (err.message === '已取消' || nativeAbort)) {
          this.hint = '验证已取消或超时，可重新尝试或使用密码登录'
        } else if (err && err.code === 401) {
          // API 401 = 会话无效 / 可信设备缺失或已过期，明确提示并突出密码登录
          this.hint = '此设备尚未信任或信任已过期，请使用密码登录'
        } else if (err && err.code && [1006001012, 1006001011, 1006001013].indexOf(err.code) > -1) {
          // 后端可信设备相关业务码：Cookie 缺失 / 会话无效 / 会话过期（统一明确口径，不泄露安全细节）
          this.hint = '此设备尚未信任或信任已过期，请使用密码登录'
        } else {
          // 其余错误（网络/断言失败等）交给统一错误处理，提示可重试
          handleError(err)
        }
      } finally {
        this.busy = false
      }
    },
    goPasswordLogin() {
      // 改用密码登录：递增代际作废本页在途 WebAuthn 解锁（旧 A 断言返回不再覆盖 B 登录）
      bumpSessionGeneration()
      uni.reLaunch({ url: '/pages/login/login' })
    },
    // 重试服务端锁定（bypassGate、不依赖 Bearer、不恢复会话）；成功后清除待重试标记
    async onRetryPendingRevoke() {
      if (this.retryRevoking) return
      this.retryRevoking = true
      try {
        const r = await useUserStore().retryRevoke()
        this.pendingRevokeType = getPendingRevoke()
        if (r === 'done') {
          this.hint = '服务器锁定已完成'
        } else if (r === 'stale') {
          // 资格已失效（期间已有新认证）：不提示、不导航
        } else if (r === 'failed') {
          this.hint = '服务器锁定仍未完成，请稍后重试'
        }
      } finally {
        this.retryRevoking = false
      }
    },
  },
}
</script>

<style scoped>
/* 默认（移动/安装态）隐藏 PC 专属展示；不影响原有节点与交互 */
.pc-only {
  display: none;
}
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
.unlock-hint {
  margin-top: 24rpx;
  font-size: 24rpx;
  color: var(--color-danger-500);
  background: var(--color-danger-100);
  border-radius: var(--radius-sm);
  padding: 14rpx 20rpx;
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

/* #ifdef H5 */
/* PC 宽屏（与 DesktopTabNav/登录页同一门控）：中性继续登录，密码为主、设备验证为次；
   移动端与安装态（display-mode:standalone / 传统 iOS 主屏）不进入此分支。 */
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  html:not(.bl-ios-standalone) .pc-only {
    display: block;
  }
  html:not(.bl-ios-standalone) .mobile-only {
    display: none;
  }
  html:not(.bl-ios-standalone) .unlock-page {
    padding: 48px 24px;
    box-sizing: border-box;
  }
  html:not(.bl-ios-standalone) .unlock-box {
    max-width: 420px;
    padding: 36px 32px;
    border-radius: 16px;
    box-shadow: var(--shadow-md);
    box-sizing: border-box;
  }
  html:not(.bl-ios-standalone) .unlock-brand {
    display: flex;
    align-items: center;
    justify-content: center;
    margin-bottom: 20px;
  }
  html:not(.bl-ios-standalone) .unlock-brand-logo {
    display: block;
    width: 48px;
    height: 48px;
    border-radius: 12px;
    margin-right: 12px;
  }
  html:not(.bl-ios-standalone) .unlock-brand-name {
    font-size: var(--pc-font-emphasis);
    font-weight: 700;
    letter-spacing: -0.01em;
    color: var(--text-primary);
  }
  html:not(.bl-ios-standalone) .unlock-title.pc-only {
    font-size: var(--pc-font-metric);
    font-weight: 600;
    line-height: 1.25;
  }
  html:not(.bl-ios-standalone) .unlock-sub.pc-only {
    margin-top: 8px;
    font-size: 14px;
    line-height: 1.6;
  }
  html:not(.bl-ios-standalone) .unlock-hint {
    margin-top: 16px;
    padding: 10px 14px;
    font-size: 13px;
    text-align: left;
    border-radius: 8px;
  }
  html:not(.bl-ios-standalone) .pc-actions {
    width: 100%;
  }
  html:not(.bl-ios-standalone) .unlock-btn {
    margin-top: 16px;
    min-height: 44px;
    line-height: 44px;
    padding: 0;
    font-size: var(--pc-font-body);
    font-weight: 600;
    border-radius: 10px;
  }
  html:not(.bl-ios-standalone) .unlock-btn-primary {
    margin-top: 28px;
  }
  html:not(.bl-ios-standalone) .unlock-btn-secondary {
    background: var(--surface);
    color: var(--color-primary-600);
    border: 1px solid var(--border);
    font-weight: 500;
  }
  html:not(.bl-ios-standalone) .unlock-device-note {
    margin-top: 10px;
    font-size: 12px;
    line-height: 1.5;
    color: var(--text-tertiary);
    text-align: center;
  }
  html:not(.bl-ios-standalone) .privacy-tip {
    margin-top: 24px;
    font-size: 12px;
    line-height: 1.6;
  }
}
/* #endif */
</style>
