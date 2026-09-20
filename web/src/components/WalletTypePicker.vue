<template>
  <view class="wallet-type-picker">
    <view v-for="g in GROUPS" :key="g.group" class="group">
      <text class="group-title">{{ g.name }}</text>
      <view class="type-grid">
        <view
          v-for="t in getTypesByGroup(g.group)"
          :key="t.type"
          class="type-item"
          :class="{ active: modelValue === t.type }"
          @tap="onSelect(t.type)"
        >
          <view class="type-icon"><text :class="iconClass(t.icon)"></text></view>
          <text class="type-name">{{ t.name }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script>
import { iconClass } from '@/utils/format'
import { GROUPS, getTypesByGroup } from '@/utils/walletType'

export default {
  name: 'WalletTypePicker',
  props: {
    modelValue: {
      type: [Number, String],
      default: null,
    },
  },
  emits: ['update:modelValue'],
  setup() {
    return { GROUPS, getTypesByGroup, iconClass }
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

.type-name {
  font-size: 22rpx;
  color: var(--text-primary);
}

.type-item.active .type-name {
  color: var(--color-primary-500);
}
</style>