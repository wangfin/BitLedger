<template>
  <view v-if="modelValue" class="dialog-mask" @tap="onCancel">
    <view class="dialog" @tap.stop>
      <view class="dialog-title">新增钱包</view>
      <view class="dialog-field">
        <text class="dialog-label">名称</text>
        <input class="dialog-input" v-model="form.name" placeholder="请输入钱包名称" />
      </view>
      <view class="dialog-field column">
        <text class="dialog-label">类型</text>
        <WalletTypePicker class="dialog-picker" v-model="form.type" />
      </view>
      <view class="dialog-field">
        <text class="dialog-label">初始余额</text>
        <input class="dialog-input" type="digit" v-model="form.balance" placeholder="0.00" />
      </view>
      <view class="dialog-actions">
        <view class="dialog-btn cancel bl-press-fade" @tap="onCancel" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">取消</view>
        <view class="dialog-btn confirm bl-press-scale" :class="{ 'bl-press-busy': saving }" role="button" tabindex="0" aria-label="保存钱包" @tap="onConfirm" @keydown.enter.prevent="onConfirm" @keydown.space.prevent="onConfirm" hover-class="bl-press-touch" hover-start-time="0" hover-stay-time="80">保存</view>
      </view>
    </view>
  </view>
</template>

<script>
import { useLedgerStore } from '@/store/ledger'
import { handleError } from '@/utils/error'
import { createWallet } from '@/api/wallet'
import WalletTypePicker from '@/components/WalletTypePicker.vue'

export default {
  name: 'WalletCreateDialog',
  components: { WalletTypePicker },
  props: {
    modelValue: { type: Boolean, default: false },
  },
  emits: ['update:modelValue', 'created'],
  data() {
    return {
      saving: false,
      form: { name: '', type: 11, balance: '' },
    }
  },
  computed: {
    currentLedgerId() { return this.ledgerStore.currentLedgerId },
  },
  created() { this.ledgerStore = useLedgerStore() },
  watch: {
    modelValue(v) { if (v) this.reset() },
  },
  methods: {
    reset() { this.form = { name: '', type: 11, balance: '' } },
    onCancel() { this.$emit('update:modelValue', false) },
    async onConfirm() {
      if (this.saving) return
      if (!this.form.name) { uni.showToast({ title: '请输入名称', icon: 'none' }); return }
      if (!this.currentLedgerId) { uni.showToast({ title: '请先选择账本', icon: 'none' }); return }
      this.saving = true
      try {
        const id = await createWallet({
          ledgerId: this.currentLedgerId,
          name: this.form.name,
          type: this.form.type,
          balance: this.form.balance !== '' ? Number(this.form.balance) : 0,
          currency: 'CNY',
          status: 0,
        })
        uni.showToast({ title: '创建成功', icon: 'success' })
        this.$emit('created', { id, name: this.form.name, type: this.form.type, groupType: Math.floor(this.form.type / 10), balance: this.form.balance === '' ? 0 : Number(this.form.balance) })
        this.$emit('update:modelValue', false)
      } catch (e) { handleError(e) }
      finally { this.saving = false }
    },
  },
}
</script>

<style scoped>
.dialog-mask { position: fixed; top:0; left:0; right:0; bottom:0; background: rgba(0,0,0,0.4); display:flex; align-items:center; justify-content:center; z-index: 9999; }
.dialog { width: 680rpx; max-height: 80vh; overflow-y: auto; background: var(--surface); border-radius: 16rpx; padding: 30rpx; }
.dialog-title { font-size: 32rpx; font-weight: bold; color: var(--text-primary); text-align: center; margin-bottom: 24rpx; }
.dialog-field { display: flex; align-items: center; padding: 20rpx 0; border-bottom: 1rpx solid var(--border); }
.dialog-field.column { display: block; }
.dialog-field.column .dialog-label { width: auto; display: block; margin-bottom: 12rpx; }
.dialog-field .dialog-picker { width: 100%; }
.dialog-label { width: 160rpx; font-size: 28rpx; color: var(--text-primary); }
.dialog-input { flex: 1; font-size: 28rpx; color: #0066cc; text-align: right; }
.dialog-actions { display: flex; margin-top: 30rpx; }
.dialog-btn { flex: 1; text-align: center; padding: 20rpx 0; border-radius: 8rpx; font-size: 30rpx; }
.dialog-btn.cancel { background: var(--bg); color: var(--text-secondary); margin-right: 20rpx; }
.dialog-btn.confirm { background: var(--color-primary-500); color: var(--text-inverse); }
@media (display-mode: browser) and (hover: hover) and (pointer: fine) and (min-width: 1100px) {
  .dialog-btn { font-size: var(--pc-font-body); }
}
</style>
