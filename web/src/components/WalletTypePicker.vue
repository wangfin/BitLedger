<template>
  <view class="wallet-type-picker">
    <view v-for="g in GROUPS" :key="g.group" class="group">
      <text class="group-title">{{ g.name }}</text>
      <view class="type-grid">
        <view
          v-for="t in getTypesByGroup(g.group)"
          :key="t.type"
          class="type-item bl-press-fade"
          :class="{ active: modelValue === t.type }"
          @tap="onSelect(t.type)" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80"
        >
          <view class="type-icon">
            <wallet-icon :type="t.type" :icon="t.icon" size="40rpx" />
          </view>
          <text class="type-name">{{ t.name }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { GROUPS, getTypesByGroup } from '@/utils/walletType'
import WalletIcon from '@/components/WalletIcon.vue'

export default {
  name: 'WalletTypePicker',
  components: { WalletIcon },
  props: {
    modelValue: {
      type: [Number, String],
      default: null,
    },
  },
  emits: ['update:modelValue'],
  setup() {
    return { GROUPS, getTypesByGroup }
  },
  methods: {
    onSelect(type) {
      this.$emit('update:modelValue', type)
    },
  },
}
</script>

<style scoped>
.group {
  margin-bottom: 24rpx;
}

.group-title {
  display: block;
  font-size: 26rpx;
  color: var(--text-tertiary);
  margin-bottom: 16rpx;
}

.type-grid {
  display: flex;
  flex-wrap: wrap;
}

.type-item {
  width: 25%;
  display: flex;
  flex-direction: column;
  align-items: center;
  margin-bottom: 24rpx;
}

.type-icon {
  width: 88rpx;
  height: 88rpx;
  border-radius: 50%;
  background: var(--bg);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 40rpx;
  color: var(--text-secondary);
  margin-bottom: 8rpx;
  transition: all 0.15s;
}

.type-item.active .type-icon {
  background: var(--color-primary-50);
  color: var(--color-primary-500);
  border: 2rpx solid var(--color-primary-500);
}

/* D 主题圆底可见性（2026-12-10）：--color-primary-50 (#1A1A1F) / --bg (#0A0A0B) 对弹层 surface (#15151A)
   仅 1.05:1 / 1.13:1，深色下改用主题内中间灰 --color-secondary-500 (#6E6E7A，≥3:1)；选中描边保留 */
[data-theme="D"] .type-icon,
.theme-D .type-icon,
[data-theme="D"] .type-item.active .type-icon,
.theme-D .type-item.active .type-icon {
  background: var(--color-secondary-500);
}

.type-name {
  font-size: 22rpx;
  color: var(--text-primary);
}

.type-item.active .type-name {
  color: var(--color-primary-500);
}
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .type-name { font-size: var(--pc-font-caption); }
}
</style>