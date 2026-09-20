<template>
  <view class="mine-page">
    <view v-if="userStore.isLogin" class="content">
      <!-- 顶部用户信息卡 -->
      <view class="mine-header">
        <image class="mine-avatar" :src="userInfo.avatar || '/static/logo.png'" mode="aspectFill" />
        <view class="mine-info">
          <view class="mine-name">{{ nicknameText }}</view>
          <view class="mine-sub">{{ username || '点击登录' }}</view>
        </view>
        <view class="mine-edit" hover-class="mine-edit-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="编辑资料（暂未开放）" @tap="onEditProfile">›</view>
      </view>

      <!-- 8 个圆形小入口网格 -->
      <view class="mine-grid">
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="钱包" @tap="goWallet">
          <view class="grid-icon grid-icon-0"><category-icon bare :icon="'yinhangka'" :name="'钱包'" size="44rpx"/></view>
          <view class="grid-label">钱包</view>
        </view>
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="账本" @tap="goLedger">
          <view class="grid-icon grid-icon-1"><category-icon bare :icon="'zhangben'" :name="'账本'" size="44rpx"/></view>
          <view class="grid-label">账本</view>
        </view>
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="分类" @tap="goCategory">
          <view class="grid-icon grid-icon-2"><category-icon bare :icon="'quanbu'" :name="'分类'" size="44rpx"/></view>
          <view class="grid-label">分类</view>
        </view>
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="标签" @tap="goTag">
          <view class="grid-icon grid-icon-3"><category-icon bare :icon="'quanyi'" :name="'标签'" size="44rpx"/></view>
          <view class="grid-label">标签</view>
        </view>
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="预算" @tap="goBudget">
          <view class="grid-icon grid-icon-4"><category-icon bare :icon="'shujutongji'" :name="'预算'" size="44rpx"/></view>
          <view class="grid-label">预算</view>
        </view>
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="周期记账" @tap="goRecurring">
          <view class="grid-icon grid-icon-0"><category-icon bare :icon="'shangtiao'" :name="'周期记账'" size="44rpx"/></view>
          <view class="grid-label">周期记账</view>
        </view>
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="AI识图" @tap="goAI">
          <view class="grid-icon grid-icon-1"><category-icon bare :icon="'saomiao'" :name="'AI识图'" size="44rpx"/></view>
          <view class="grid-label">AI识图</view>
        </view>
        <view class="mine-grid-item" hover-class="mine-grid-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="模板" @tap="goTemplate">
          <view class="grid-icon grid-icon-2"><category-icon bare :icon="'dingdanchaxun'" :name="'模板'" size="44rpx"/></view>
          <view class="grid-label">模板</view>
        </view>
      </view>

      <!-- 长条菜单 -->
      <view class="mine-menu">
        <!-- #ifdef H5 -->
        <view v-if="tokenMonitorVisible" class="mine-menu-item" hover-class="mine-menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="Token Monitor" @tap="goTokenMonitor">
          <category-icon bare :icon="'shujutongji'" :name="'Token Monitor'" size="36rpx"/>
          <view class="menu-text">Token Monitor</view>
          <view class="menu-arrow">›</view>
        </view>
        <!-- #endif -->
        <view class="mine-menu-item" hover-class="mine-menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="首页数据卡片" @tap="goDashboard">
          <category-icon bare :icon="'shujutongji'" :name="'数据卡片'" size="36rpx"/>
          <view class="menu-text">首页数据卡片</view>
          <view class="menu-arrow">›</view>
        </view>
        <view class="mine-menu-item" hover-class="mine-menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="主题外观" @tap="goTheme">
          <category-icon bare :icon="'shezhi'" :name="'主题外观'" size="36rpx"/>
          <view class="menu-text">主题外观</view>
          <view class="theme-current">当前：{{ currentThemeName }}</view>
          <view class="menu-arrow">›</view>
        </view>
        <view class="mine-menu-item" hover-class="mine-menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="安全与登录" @tap="goSecurity">
          <category-icon bare :icon="'zhinengshebei'" :name="'安全与登录'" size="36rpx"/>
          <view class="menu-text">安全与登录</view>
          <view class="menu-arrow">›</view>
        </view>
        <view class="mine-menu-item" hover-class="mine-menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="数据备份" @tap="goBackup">
          <category-icon bare :icon="'baoguo'" :name="'数据备份'" size="36rpx"/>
          <view class="menu-text">数据备份</view>
          <view class="menu-arrow">›</view>
        </view>
        <view class="mine-menu-item" hover-class="mine-menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="云同步（暂未开放）" @tap="goCloudSync">
          <category-icon bare :icon="'yunshubanyun'" :name="'云同步'" size="36rpx"/>
          <view class="menu-text">云同步</view>
          <view class="menu-badge">暂未开放</view>
          <view class="menu-arrow">›</view>
        </view>
        <view class="mine-menu-item" hover-class="mine-menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="关于 BitLedger" @tap="goAbout">
          <category-icon bare :icon="'xinfengjinghua'" :name="'关于'" size="36rpx"/>
          <view class="menu-text">关于 BitLedger</view>
          <view class="menu-arrow">›</view>
        </view>
      </view>

      <!-- 更多：仅保留网格/长条菜单未覆盖的入口；与上方完全同目标路由的重复项已收敛（预算/钱包/标签/周期记账/数据备份保留在上方网格与长条菜单） -->
      <view class="menu-section-title">更多</view>

      <view class="menu-item" hover-class="menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="我的资产" @tap="goAsset">
        <text class="menu-label">我的资产</text>
        <text class="menu-arrow">›</text>
      </view>

      <view class="menu-item" hover-class="menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="分类关键词" @tap="goCategoryKeyword">
        <text class="menu-label">分类关键词</text>
        <text class="menu-arrow">›</text>
      </view>

      <view class="menu-item" hover-class="menu-item-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="愿望清单" @tap="goWishlist">
        <text class="menu-label">愿望清单</text>
        <text class="menu-arrow">›</text>
      </view>

      <!-- 退出登录 -->
      <view class="logout-btn" hover-class="logout-btn-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="退出登录" @tap="onLogout">
        <text>退出登录</text>
      </view>
    </view>

    <!-- 未登录态 -->
    <view v-else class="content">
      <view class="not-login">
        <text class="not-login-title">你还未登录</text>
        <text class="not-login-tip">登录后可管理你的账本与账单</text>
      </view>
      <view class="login-btn" hover-class="login-btn-hover" hover-start-time="0" hover-stay-time="100" role="button" aria-label="去登录" @tap="goLogin">
        <text>去登录</text>
      </view>
    </view>
  </view>
</template>

<script>
import CategoryIcon from '@/components/CategoryIcon.vue'
import { useUserStore } from '@/store/user'
import { useThemeStore } from '@/store/theme'
import { getTokenMonitorAccess } from '@/api/tokenMonitor'

const THEME_NAMES = {
  A: 'iOS 17 标准清爽',
  B: 'Notion 极简黑白',
  C: '和风治愈暖调',
  D: '深色夜间护眼',
  E: 'iOS 17 暖橙',
}

export default {
  name: 'MineIndex',
  components: { CategoryIcon },
  data() {
    return {
      userInfo: {},
      tokenMonitorVisible: false,
    }
  },
  computed: {
    username() {
      return (this.userStore.userInfo && this.userStore.userInfo.username) || ''
    },
    nicknameText() {
      return (
        (this.userStore.userInfo && this.userStore.userInfo.nickname) ||
        this.username ||
        '未登录'
      )
    },
    avatarText() {
      const s = this.nicknameText
      return s ? s.charAt(0).toUpperCase() : '?'
    },
    currentThemeName() {
      return (this.themeStore && THEME_NAMES[this.themeStore.theme]) || 'iOS 17 标准清爽'
    },
  },
  created() {
    this.userStore = useUserStore()
    this.themeStore = useThemeStore()
  },
  onShow() {
    this.syncUserInfo()
    this.ensureUserInfo()
    // 仅 H5 检查 Token Monitor 权限；失败默认隐藏入口
    // #ifdef H5
    this.checkTokenMonitorAccess()
    // #endif
  },
  methods: {
    // 从 store 同步当前用户信息到顶部卡
    syncUserInfo() {
      this.userInfo = this.userStore.userInfo || {}
    },
    // 查询 Token Monitor 权限：仅有权用户展示入口；失败（未启用/无权限/网络）一律隐藏
    async checkTokenMonitorAccess() {
      try {
        const allowed = await getTokenMonitorAccess()
        this.tokenMonitorVisible = allowed === true
      } catch (e) {
        this.tokenMonitorVisible = false
      }
    },
    async ensureUserInfo() {
      if (this.userStore.isLogin) {
        try {
          await this.userStore.fetchMe()
          this.syncUserInfo()
        } catch (e) {
          // 401 已在 request 层处理跳转，其余静默
        }
      }
    },
    goLogin() {
      uni.reLaunch({ url: '/pages/login/login' })
    },
    // 编辑资料：暂未实现，仅提示
    onEditProfile() {
      uni.showToast({ title: '编辑资料开发中', icon: 'none' })
    },
    goDashboard() {
      uni.navigateTo({ url: '/pages/dashboard/manage' })
    },
    goTokenMonitor() {
      uni.navigateTo({ url: '/pages/token-monitor/index' })
    },
    goTheme() {
      uni.navigateTo({ url: '/pages/theme/index' })
    },
    goSecurity() {
      uni.navigateTo({ url: '/pages/security/index' })
    },
    goCloudSync() {
      uni.showToast({ title: '云同步未上线', icon: 'none' })
    },
    goAbout() {
      uni.showToast({ title: 'BitLedger v0.1', icon: 'none' })
    },
    goLedger() {
      uni.navigateTo({ url: '/pages/ledger/list' })
    },
    goCategory() {
      uni.navigateTo({ url: '/pages/category/list' })
    },
    goAI() {
      uni.navigateTo({ url: '/pages/ai/ocr' })
    },
    goTemplate() {
      // 模板记账已实现：进入记一笔页的「从模板」流程
      uni.navigateTo({ url: '/pages/bill/add?mode=template' })
    },
    goBudget() {
      uni.navigateTo({ url: '/pages/budget/index' })
    },
    goAsset() {
      uni.navigateTo({ url: '/pages/asset/index' })
    },
    goWallet() {
      uni.navigateTo({ url: '/pages/wallet/list' })
    },
    goTag() {
      uni.navigateTo({ url: '/pages/tag/list' })
    },
    goCategoryKeyword() {
      uni.navigateTo({ url: '/pages/category-keyword/list' })
    },
    goRecurring() {
      uni.navigateTo({ url: '/pages/recurring/list' })
    },
    goWishlist() {
      uni.navigateTo({ url: '/pages/wishlist/list' })
    },
    goBackup() {
      uni.navigateTo({ url: '/pages/backup/index' })
    },
    onLogout() {
      uni.showModal({
        title: '提示',
        content: '确定退出登录吗？将同时撤销本机的可信设备状态。',
        success: (res) => {
          if (res.confirm) {
            this.userStore.logout()
          }
        },
      })
    },
  },
}
</script>

<style scoped>
.mine-page {
  min-height: 100vh;
  background: var(--bg);
}

.content {
  padding: 30rpx;
}

/* 用户信息 */
.profile {
  display: flex;
  align-items: center;
  padding: 40rpx 30rpx;
  background: var(--surface);
  border-radius: 16rpx;
}

.avatar {
  width: 110rpx;
  height: 110rpx;
  border-radius: 50%;
  background: var(--color-primary-50);
  color: var(--color-primary-500);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 48rpx;
  font-weight: bold;
  margin-right: 26rpx;
  flex-shrink: 0;
}

.info {
  display: flex;
  flex-direction: column;
}

.nickname {
  font-size: 36rpx;
  font-weight: bold;
  color: var(--text-primary);
}

.username {
  margin-top: 8rpx;
  font-size: 26rpx;
  color: var(--text-tertiary);
}

/* 菜单 */
.menu-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 24rpx;
  padding: 30rpx;
  background: var(--surface);
  border-radius: 12rpx;
}
.menu-item-hover {
  background: var(--color-primary-50);
}

.menu-label {
  font-size: 30rpx;
  color: var(--text-primary);
}

.menu-arrow {
  font-size: 30rpx;
  color: var(--text-secondary);
}

/* 退出 */
.logout-btn {
  margin-top: 60rpx;
  padding: 28rpx 0;
  text-align: center;
  background: var(--surface);
  border-radius: 12rpx;
  color: #ff4d4f;
  font-size: 32rpx;
  font-weight: bold;
}
.logout-btn-hover {
  background: var(--color-danger-100);
  opacity: 0.85;
}

/* 未登录态 */
.not-login {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 80rpx 0 20rpx;
  background: var(--surface);
  border-radius: 16rpx;
}

.not-login-title {
  font-size: 34rpx;
  color: var(--text-primary);
  font-weight: bold;
  margin-bottom: 12rpx;
}

.not-login-tip {
  font-size: 26rpx;
  color: var(--text-tertiary);
}

.login-btn {
  margin-top: 60rpx;
  padding: 28rpx 0;
  text-align: center;
  background: var(--color-primary-500);
  border-radius: 12rpx;
  color: var(--text-inverse);
  font-size: 32rpx;
  font-weight: bold;
}
.login-btn-hover {
  opacity: 0.85;
}

/* ===== M5 新增：顶部用户卡 + 圆形入口网格 + 长条菜单 ===== */
.mine-header {
  display: flex;
  align-items: center;
  gap: 24rpx;
  background: linear-gradient(135deg, var(--color-primary-500), var(--color-primary-500));
  padding: 60rpx 32rpx 40rpx;
  color: var(--text-inverse);
}
.mine-avatar {
  width: 120rpx;
  height: 120rpx;
  border-radius: 50%;
  background: var(--surface);
  border: 4rpx solid rgba(255,255,255,0.5);
}
.mine-info {
  flex: 1;
}
.mine-name {
  font-size: 36rpx;
  font-weight: 600;
}
.mine-sub {
  font-size: 24rpx;
  opacity: 0.85;
  margin-top: 8rpx;
}
.mine-edit {
  font-size: 48rpx;
  opacity: 0.7;
  padding: 16rpx 24rpx;
  border-radius: 16rpx;
  line-height: 1;
}
.mine-edit-hover {
  background: rgba(255,255,255,0.2);
}
.mine-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 24rpx 16rpx;
  padding: 32rpx 24rpx;
  background: var(--surface);
  margin: -32rpx 24rpx 0;
  border-radius: 16rpx;
  position: relative;
  z-index: 1;
  box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.04);
}
.mine-grid-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12rpx;
  border-radius: 16rpx;
  padding: 8rpx 0;
}
.mine-grid-item-hover {
  background: var(--color-primary-50);
  opacity: 0.85;
}
.grid-icon {
  width: 96rpx;
  height: 96rpx;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 44rpx;
}
.grid-icon-text {
  font-size: 44rpx;
  line-height: 1;
}
/* 我的页 8 圆形入口 统一主题淡蓝圆底（与首页/记一笔分类图标一致，不再5色循环） */
.grid-icon-0,
.grid-icon-1,
.grid-icon-2,
.grid-icon-3,
.grid-icon-4 { background: var(--color-primary-100); color: var(--color-primary-600); }
.grid-label {
  font-size: 24rpx;
  color: var(--text-primary);
}
.mine-menu {
  background: var(--surface);
  margin: 24rpx;
  border-radius: 16rpx;
  overflow: hidden;
  box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.04);
}
.mine-menu-item {
  display: flex;
  align-items: center;
  gap: 20rpx;
  padding: 28rpx 32rpx;
  border-bottom: 1rpx solid var(--border);
}
.mine-menu-item:last-child {
  border-bottom: none;
}
.mine-menu-item-hover {
  background: var(--color-primary-50);
}
/* 菜单内 SVG 图标：收敛 ci 容器尺寸，与兄弟项高度一致、垂直居中 */
.mine-menu-item :deep(.ci) {
  width: 36rpx;
  height: 36rpx;
  flex-shrink: 0;
}
.menu-text {
  flex: 1;
  font-size: 28rpx;
  color: var(--text-primary);
}
.menu-arrow {
  font-size: 36rpx;
  color: var(--text-secondary);
}
.menu-badge {
  font-size: 20rpx;
  padding: 2rpx 12rpx;
  border-radius: 16rpx;
  background: var(--color-warning-100);
  color: var(--color-warning-700);
}
.menu-section-title {
  margin: 24rpx 4rpx 0;
  font-size: 26rpx;
  color: var(--text-tertiary);
}
.theme-current {
  font-size: 24rpx;
  color: var(--text-tertiary);
}
</style>