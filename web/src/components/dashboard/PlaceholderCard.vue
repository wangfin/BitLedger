<template>
  <view class="placeholder-card">
    <text class="placeholder-icon">⏳</text>
    <view class="placeholder-title">{{ title }}</view>
    <view class="placeholder-sub">即将上线</view>
  </view>
</template>
<script>
export default {
  name: 'PlaceholderCard',
  props: { title: { type: String, default: '功能' } }
}
</script>
<style scoped>
.placeholder-card {
  background: #FAFAFA; border: 2rpx dashed #DDD; border-radius: 16rpx;
  padding: 40rpx 24rpx; margin: 16rpx 24rpx; text-align: center;
}
.placeholder-icon { font-size: 60rpx; display: block; }
.placeholder-title { font-size: 30rpx; color: var(--text-secondary); margin-top: 12rpx; }
.placeholder-sub { font-size: 24rpx; color: var(--text-tertiary); margin-top: 8rpx; }
</style>
