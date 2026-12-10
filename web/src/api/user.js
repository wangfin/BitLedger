import { put } from '@/utils/request'

/**
 * 用户管理相关接口
 * 后端：PUT /user/theme（theme 为 @RequestParam）
 */

/**
 * 更新当前用户主题（A/B/C/D/E）
 * 后端 PUT /user/theme 以 query 接收 theme（@RequestParam("theme")），
 * 故第三个参数传 query 对象 { theme }（put 的 data 走 JSON body，此处 body 传空）
 * @param {String} theme 主题值
 * @returns {Promise<Boolean>}
 */
export function updateUserTheme(theme) {
  return put('/user/theme', {}, { theme })
}

/** 更新当前登录用户昵称；成功响应 data 为 null。 */
export function updateUserNickname(nickname) {
  return put('/user/nickname', { nickname })
}
