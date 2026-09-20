import { post, BASE_URL } from '@/utils/request'
import { getAuthToken, clearAuthToken } from '@/utils/authToken'

/**
 * AI 自然语言查账 / 智能洞察相关接口
 * 后端：POST /ai/query-bills、POST /ai/monthly-report、POST /ai/ocr-bill
 */

/**
 * 自然语言查账：AI 解析查询条件，后端映射后查库
 * @param {Object} data { ledgerId, question }
 * @returns {Promise<Object>} AiQueryResultVO: { type, timeRange, billTimeStart, billTimeEnd, categoryName, keyword, description, summary:{totalExpense,totalIncome,balance}, bills:BillVO[], total }
 */
export function queryBills(data) {
  return post('/ai/query-bills', data)
}

/**
 * AI 月度报告
 * @param {Object} data { ledgerId, month? } month=yyyy-MM，可空
 * @returns {Promise<Object>} AiMonthlyReportVO: { month, report, currentSummary, lastSummary, categoryList }
 */
export function monthlyReport(data) {
  return post('/ai/monthly-report', data)
}

/**
 * 通用文件上传（multipart/form-data），自动带 Authorization 头
 * 解包后端 CommonResult（与 request.js 同样规则）
 * @param {String} url 接口路径（相对 /api）
 * @param {File|Object} file 上传文件（H5 为 File）
 * @param {Object} formData 额外表单字段
 * @returns {Promise<any>} resolve 为 CommonResult.data
 */
function uploadFile(url, file, formData = {}) {
  const token = getAuthToken()
  const header = {}
  if (token) {
    header['Authorization'] = `Bearer ${token}`
  }

  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: `${BASE_URL}${url}`,
      filePath: file,
      name: 'file',
      formData,
      header,
      success: (res) => {
        let body = res.data
        if (typeof body === 'string') {
          try {
            body = JSON.parse(body)
          } catch (e) {
            reject({ code: -1, msg: '响应格式异常' })
            return
          }
        }
        if (body && typeof body === 'object' && 'code' in body) {
          if (body.code === 0) {
            resolve(body.data)
          } else if (body.code === 401) {
            // 登录失效：清内存 token 并跳转解锁页
            clearAuthToken()
            uni.removeStorageSync('bitledger_current_ledger')
            uni.reLaunch({ url: '/pages/unlock/index' })
            reject({ code: 401, msg: '登录已失效' })
          } else {
            reject({ code: body.code, msg: body.msg || '请求失败' })
          }
        } else {
          reject({ code: -1, msg: '响应格式异常' })
        }
      },
      fail: (err) => {
        reject({ code: -1, msg: err.errMsg || '网络异常' })
      },
    })
  })
}

/**
 * AI 识别支付截图，返回预填记账数据
 * @param {Object} file 图片文件对象（H5 下为 File）
 * @param {Number} ledgerId 当前账本 id
 * @returns {Promise<Object>} AiOcrResultVO { success, type, amount, billTime, merchant, remark, categoryGuess }
 */
export function ocrBill(file, ledgerId) {
  return uploadFile('/ai/ocr-bill', file, { ledgerId })
}

/**
 * AI 生成"不计入收支"批量建议（返回预览清单）
 * 后端 POST /ai/purify-suggest，@RequestParam 接收（post 不支持 params，故拼 query string）
 * @param {Number} ledgerId 账本 id
 * @param {Array<Number>} [billIds] 指定账单 id（可选）
 * @returns {Promise<Object>} AiPurifySuggestVO { items, suggestCount, totalCount }
 */
export function purifySuggest(ledgerId, billIds) {
  let url = `/ai/purify-suggest?ledgerId=${ledgerId}`
  if (billIds && billIds.length) {
    const qs = billIds.map((id) => `billIds=${encodeURIComponent(id)}`).join('&')
    url = `${url}&${qs}`
  }
  return post(url, null)
}

/**
 * 批量确认写入"不计入收支"标记
 * @param {Object} data { ledgerId, items:[{billId, excludeFromStat}] }
 * @returns {Promise<Number>} 实际写入条数
 */
export function purifyBatch(data) {
  return post('/ai/purify-batch', data)
}

/**
 * AI 一句话记账（只预填，不落库）
 * 后端：POST /ai/parse-bill
 * @param {Object} data { ledgerId, text } text 建议 1~200 字
 * @returns {Promise<Object>} AiParseBillVO: { success, type, amount, billTime, walletId, categoryId, remark }
 *     各字段缺省或不合法时为空值，不伪造 ID；用户确认后走 /bill/create
 */
export function parseBill(data) {
  return post('/ai/parse-bill', data)
}

/**
 * 多账本场景组合（后端算数、AI 解释）
 * 后端：POST /ai/scene-report
 * @param {Object} data { ledgerIds:[1..10], start, end, sceneName?, question? }
 *     start/end = yyyy-MM-dd HH:mm:ss，左闭右开且 start<end、跨度最长 366 天；
 *     结束日期按"含当天"自然日语义传次日 00:00:00
 * @returns {Promise<Object>} AiSceneReportVO:
 *     { sceneName, start, end, totalIncome, totalExpense, balance, billCount,
 *       ledgerList:[{ledgerId, ledgerName, income, expense, balance, billCount, incomeRatio, expenseRatio}], summary }
 *     数字与占比全部由后端统计层计算（BigDecimal 明确舍入）；场景不持久化、不自动打标签
 */
export function sceneReport(data) {
  return post('/ai/scene-report', data)
}

/**
 * AI 周期发现（只建议，不自动创建）
 * 后端：POST /ai/recurring-suggest
 * @param {Object} data { ledgerId, lookbackDays?, limit? } lookbackDays 默认 180、范围 30~365；limit 默认 10、上限 20
 * @returns {Promise<Object>} AiRecurringSuggestVO: { candidates:[{type, walletId, categoryId, amount, periodType, dayOfMonth, dayOfWeek, remark, confidence, occurrenceCount, dateList:[yyyy-MM-dd...], reason}] }
 *     occurrenceCount/dateList 为后端按真实账单统计（供用户核对），前端候选展示次数与最近日期
 *     用户点"采用"只把值填入现有创建表单，再点保存走 /recurring/create
 */
export function recurringSuggest(data) {
  return post('/ai/recurring-suggest', data)
}