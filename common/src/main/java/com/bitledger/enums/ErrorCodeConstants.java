package com.bitledger.enums;

import com.bitledger.utils.ErrorCode;

/**
 * 业务错误码
 */
public class ErrorCodeConstants {

    private ErrorCodeConstants() {
    }

    // ========== 钱包模块 1-001-000-000 ==========
    /** 钱包不存在 */
    public static final ErrorCode WALLET_NOT_EXISTS = new ErrorCode(1_001_000_001, "钱包不存在");
    /** 钱包名称已存在 */
    public static final ErrorCode WALLET_NAME_EXISTS = new ErrorCode(1_001_000_002, "钱包名称已存在");
    /** 钱包所属账本不存在 */
    public static final ErrorCode WALLET_LEDGER_NOT_MATCH = new ErrorCode(1_001_000_003, "钱包所属账本不存在");
    /** 钱包类型不合法 */
    public static final ErrorCode WALLET_TYPE_INVALID = new ErrorCode(1_001_000_004, "钱包类型不合法");
    /** 该钱包下存在账单，不能删除 */
    public static final ErrorCode WALLET_HAS_BILLS = new ErrorCode(1_001_000_005, "该钱包下存在账单，不能删除");
    /** 钱包与账本归属不匹配 */
    public static final ErrorCode WALLET_LEDGER_MISMATCH = new ErrorCode(1_001_000_006, "钱包与账本归属不匹配");

    // ========== 账本模块 1-002-000-000 ==========
    /** 账本不存在 */
    public static final ErrorCode LEDGER_NOT_EXISTS = new ErrorCode(1_002_000_001, "账本不存在");
    /** 账本名称已存在 */
    public static final ErrorCode LEDGER_NAME_EXISTS = new ErrorCode(1_002_000_002, "账本名称已存在");
    /** 该账本下存在钱包或账单，不能删除 */
    public static final ErrorCode LEDGER_HAS_DATA = new ErrorCode(1_002_000_003, "该账本下存在钱包或账单，不能删除");

    // ========== 分类模块 1-003-000-000 ==========
    /** 分类不存在 */
    public static final ErrorCode CATEGORY_NOT_EXISTS = new ErrorCode(1_003_000_001, "分类不存在");
    /** 分类名称已存在 */
    public static final ErrorCode CATEGORY_NAME_EXISTS = new ErrorCode(1_003_000_002, "分类名称已存在");
    /** 父分类不存在 */
    public static final ErrorCode CATEGORY_PARENT_NOT_EXISTS = new ErrorCode(1_003_000_003, "父分类不存在");
    /** 该分类下存在账单，不能删除 */
    public static final ErrorCode CATEGORY_HAS_BILLS = new ErrorCode(1_003_000_004, "该分类下存在账单，不能删除");
    /** 二级分类类型必须与一级分类一致 */
    public static final ErrorCode CATEGORY_TYPE_PARENT_MISMATCH = new ErrorCode(1_003_000_005, "二级分类类型必须与一级分类一致");
    /** 预置分类全局只读，不能修改或删除 */
    public static final ErrorCode CATEGORY_PRESET_READ_ONLY = new ErrorCode(1_003_000_006, "预置分类为全局只读，不能修改或删除");

    // ========== 账单模块 1-004-000-000 ==========
    /** 账单不存在 */
    public static final ErrorCode RECORD_NOT_EXISTS = new ErrorCode(1_004_000_001, "账单不存在");
    /** 账单类型与分类类型不一致 */
    public static final ErrorCode RECORD_CATEGORY_TYPE_MISMATCH = new ErrorCode(1_004_000_002, "账单类型与分类类型不一致");
    /** 钱包或分类与账单所属账本不匹配 */
    public static final ErrorCode RECORD_LEDGER_MISMATCH = new ErrorCode(1_004_000_003, "钱包或分类与账单所属账本不匹配");
    /** 转出与转入钱包不能相同 */
    public static final ErrorCode TRANSFER_WALLET_SAME = new ErrorCode(1_004_000_004, "转出与转入钱包不能相同");
    /** 转账两钱包必须属于同一账本 */
    public static final ErrorCode TRANSFER_WALLET_NOT_MATCH = new ErrorCode(1_004_000_005, "转账两钱包必须属于同一账本");
    /** 转账与收支账单类型不可互改 */
    public static final ErrorCode TRANSFER_TYPE_CHANGE_DENIED = new ErrorCode(1_004_000_006, "转账与收支账单类型不可互改");
    /** 借出/借入/还款关联钱包类型不正确 */
    public static final ErrorCode DEBT_WALLET_TYPE_MISMATCH = new ErrorCode(1_004_000_007, "借出/借入/还款关联钱包类型不正确");
    /** 仅支出账单可退款 */
    public static final ErrorCode REFUND_TYPE_INVALID = new ErrorCode(1_004_000_008, "仅支出账单可以退款");
    /** 该账单已被退款，不能重复退款 */
    public static final ErrorCode REFUND_ALREADY_EXISTS = new ErrorCode(1_004_000_009, "该账单已被退款");
    /** 已退款的原账单不能直接删除，请先删除退款账单 */
    public static final ErrorCode REFUND_SOURCE_CANNOT_DELETE = new ErrorCode(1_004_000_010, "已退款的原账单不能直接删除，请先删除退款账单");
    /** 普通账单不允许提交周期规则编号或期次标识 */
    public static final ErrorCode RECURRING_FIELD_FORBIDDEN = new ErrorCode(1_004_000_011, "普通账单不允许指定周期记账关联");
    /** 退款账单不允许修改（请先删除退款记录） */
    public static final ErrorCode REFUND_BILL_UPDATE_DENIED = new ErrorCode(1_004_000_012, "退款账单不允许修改，请先删除退款记录");
    /** 普通账单不允许修改为退款类型 */
    public static final ErrorCode REFUND_TYPE_CHANGE_DENIED = new ErrorCode(1_004_000_013, "普通账单不允许修改为退款类型");

    // ========== 统计模块 1-005-000-000 ==========
    /** 统计时间范围不正确 */
    public static final ErrorCode STATS_TIME_RANGE_INVALID = new ErrorCode(1_005_000_001, "统计时间范围不正确");
    /** 统计粒度不正确 */
    public static final ErrorCode STATS_GRANULARITY_INVALID = new ErrorCode(1_005_000_002, "统计粒度不正确");

    // ========== 用户模块 1-006-000-000 ==========
    /** 用户不存在 */
    public static final ErrorCode USER_NOT_EXISTS = new ErrorCode(1_006_000_001, "用户不存在");
    /** 用户名或密码错误 */
    public static final ErrorCode USER_PASSWORD_ERROR = new ErrorCode(1_006_000_002, "用户名或密码错误");
    /** 用户名已存在 */
    public static final ErrorCode USER_USERNAME_EXISTS = new ErrorCode(1_006_000_003, "用户名已存在");
    /** 账号已被禁用 */
    public static final ErrorCode USER_DISABLED = new ErrorCode(1_006_000_004, "账号已被禁用");
    /** 主题值不合法，仅支持 A/B/C/D/E */
    public static final ErrorCode USER_THEME_INVALID = new ErrorCode(1_006_000_005, "主题值不合法，仅支持 A/B/C/D/E");
    /** 未填写图形验证码 */
    public static final ErrorCode CAPTCHA_REQUIRED = new ErrorCode(1_006_000_006, "请输入图形验证码");
    /** 图形验证码错误 */
    public static final ErrorCode CAPTCHA_NOT_MATCH = new ErrorCode(1_006_000_007, "图形验证码错误");
    /** 图形验证码已失效 */
    public static final ErrorCode CAPTCHA_EXPIRED = new ErrorCode(1_006_000_008, "图形验证码已失效，请刷新后重试");
    /** 注册功能已关闭 */
    public static final ErrorCode REGISTER_DISABLED = new ErrorCode(1_006_000_009, "注册功能已关闭");
    /** 旧密码错误 */
    public static final ErrorCode USER_OLD_PASSWORD_ERROR = new ErrorCode(1_006_000_010, "旧密码错误");
    /** 两次输入的新密码不一致 */
    public static final ErrorCode USER_PASSWORD_CONFIRM_MISMATCH = new ErrorCode(1_006_000_011, "两次输入的新密码不一致");
    /** 新密码与旧密码相同 */
    public static final ErrorCode USER_PASSWORD_SAME_AS_OLD = new ErrorCode(1_006_000_012, "新密码不能与旧密码相同");
    /** 修改密码并发冲突（密码已被他人修改，请重新登录后重试） */
    public static final ErrorCode USER_PASSWORD_CONFLICT = new ErrorCode(1_006_000_013, "修改密码失败，请重新登录后重试");

    // ========== 认证（WebAuthn + 可信设备）模块 1-006-001-000 ==========
    /** WebAuthn 功能未启用 */
    public static final ErrorCode WEBAUTHN_NOT_ENABLED = new ErrorCode(1_006_001_001, "设备验证功能未启用");
    /** 当前环境不支持 WebAuthn（非安全上下文 / 非 HTTPS / 无平台认证器） */
    public static final ErrorCode WEBAUTHN_UNSUPPORTED = new ErrorCode(1_006_001_002, "当前环境不支持设备验证");
    /** 挑战码缺失 / 已过期 / 被消费 */
    public static final ErrorCode WEBAUTHN_CHALLENGE_INVALID = new ErrorCode(1_006_001_003, "验证请求已过期，请重新开始");
    /** 挑战码与操作不匹配（操作类型/用户/设备不符） */
    public static final ErrorCode WEBAUTHN_CHALLENGE_MISMATCH = new ErrorCode(1_006_001_004, "验证请求不匹配，请重新开始");
    /** 请求来源（Origin）不在白名单 */
    public static final ErrorCode WEBAUTHN_ORIGIN_NOT_ALLOWED = new ErrorCode(1_006_001_005, "请求来源不被允许");
    /** RP ID 不匹配 */
    public static final ErrorCode WEBAUTHN_RP_ID_MISMATCH = new ErrorCode(1_006_001_006, "验证请求与设备不匹配");
    /** 未发现可用凭据 */
    public static final ErrorCode WEBAUTHN_CREDENTIAL_NOT_FOUND = new ErrorCode(1_006_001_007, "未找到已信任的设备，请使用密码登录");
    /** 凭据验证失败（UV 缺失 / 签名 / challenge 等） */
    public static final ErrorCode WEBAUTHN_ASSERTION_INVALID = new ErrorCode(1_006_001_008, "设备验证失败，请重试");
    /** 凭据签名计数器异常（回退等） */
    public static final ErrorCode WEBAUTHN_COUNTER_ERROR = new ErrorCode(1_006_001_009, "设备验证异常，请重新登录");
    /** 凭据已撤销/被禁用 */
    public static final ErrorCode WEBAUTHN_CREDENTIAL_REVOKED = new ErrorCode(1_006_001_010, "该设备已关闭验证，请重新开启");
    /** 可信设备会话不存在/过期/被撤销 */
    public static final ErrorCode DEVICE_SESSION_INVALID = new ErrorCode(1_006_001_011, "可信设备已过期，请使用密码登录");
    /** 可信设备 Cookie 缺失 */
    public static final ErrorCode DEVICE_COOKIE_MISSING = new ErrorCode(1_006_001_012, "未检测到可信设备，请使用密码登录");
    /** 缺少可信设备 Cookie */
    public static final ErrorCode DEVICE_SESSION_EXPIRED = new ErrorCode(1_006_001_013, "可信设备已过期，请使用密码登录");
    /** 关闭设备验证时需要一次新的设备验证 */
    public static final ErrorCode WEBAUTHN_DISABLE_REQUIRES_ASSERTION = new ErrorCode(1_006_001_014, "关闭设备验证前需先完成一次设备验证");
    /** 该用户已启用设备验证（单凭据策略，不允许重复注册，请使用重新信任） */
    public static final ErrorCode WEBAUTHN_CREDENTIAL_EXISTS = new ErrorCode(1_006_001_015, "设备验证已开启，如需更换请先关闭后重新开启");

    // ========== 数据导入 1-007-000-000 ==========
    /** 导入文件为空 */
    public static final ErrorCode IMPORT_FILE_EMPTY = new ErrorCode(1_007_000_001, "导入文件为空");
    /** 导入文件格式不支持 */
    public static final ErrorCode IMPORT_FILE_FORMAT_UNSUPPORTED = new ErrorCode(1_007_000_002, "导入文件格式不支持，仅支持 xls/xlsx");
    /** 导入数据为空 */
    public static final ErrorCode IMPORT_DATA_EMPTY = new ErrorCode(1_007_000_003, "导入数据为空，未解析到有效账单");
    /** 导入文件解析失败 */
    public static final ErrorCode IMPORT_PARSE_FAIL = new ErrorCode(1_007_000_004, "导入文件解析失败");
    /** 导入文件大小超限（上限 20MB） */
    public static final ErrorCode IMPORT_FILE_TOO_LARGE = new ErrorCode(1_007_000_005, "导入文件大小超限，最大支持 20MB");

    // ========== 预算模块 1-008-000-000 ==========
    /** 预算不存在 */
    public static final ErrorCode BUDGET_NOT_EXISTS = new ErrorCode(1_008_000_001, "预算不存在");
    /** 该账本当月该分类预算已存在 */
    public static final ErrorCode BUDGET_MONTH_EXISTS = new ErrorCode(1_008_000_002, "该账本当月该分类预算已存在");

    // ========== AI 分类模块 1-009-000-000 ==========
    /** 未配置 AI（base-url/api-key/model 缺失） */
    public static final ErrorCode AI_NOT_CONFIGURED = new ErrorCode(1_009_000_001, "AI 分类未配置");
    /** AI 分类功能未启用 */
    public static final ErrorCode AI_NOT_ENABLED = new ErrorCode(1_009_000_002, "AI 分类功能未启用");
    /** AI 调用失败（超时/网络/非 2xx） */
    public static final ErrorCode AI_CALL_FAIL = new ErrorCode(1_009_000_003, "AI 调用失败");
    /** AI 返回无法解析为合法 JSON */
    public static final ErrorCode AI_RESPONSE_PARSE_FAIL = new ErrorCode(1_009_000_004, "AI 返回结果解析失败");
    /** AI 分类所需兜底分类（其他支出/其他收入）缺失 */
    public static final ErrorCode AI_FALLBACK_CATEGORY_MISSING = new ErrorCode(1_009_000_005, "兜底分类缺失，无法进行 AI 分类");

    // ========== 标签模块 1-010-000-000 ==========
    /** 标签不存在 */
    public static final ErrorCode TAG_NOT_EXISTS = new ErrorCode(1_010_000_001, "标签不存在");
    /** 标签名称已存在 */
    public static final ErrorCode TAG_NAME_EXISTS = new ErrorCode(1_010_000_002, "标签名称已存在");
    /** 标签与账单所属账本不匹配 */
    public static final ErrorCode TAG_LEDGER_MISMATCH = new ErrorCode(1_010_000_003, "标签与账单所属账本不匹配");
    /** 单账单标签数量不能超过 5 个 */
    public static final ErrorCode TAG_COUNT_EXCEED = new ErrorCode(1_010_000_005, "单账单标签数量不能超过 5 个");

    // ========== 分类关键词模块 1-011-000-000 ==========
    /** 分类关键词规则不存在 */
    public static final ErrorCode CATEGORY_KEYWORD_NOT_EXISTS = new ErrorCode(1_011_000_001, "分类关键词规则不存在");
    /** 同一账本下关键词已存在 */
    public static final ErrorCode CATEGORY_KEYWORD_NAME_EXISTS = new ErrorCode(1_011_000_002, "同一账本下关键词已存在");
    /** 分类不存在或不属于该账本 */
    public static final ErrorCode CATEGORY_KEYWORD_CATEGORY_NOT_MATCH = new ErrorCode(1_011_000_003, "分类不存在或不属于该账本");

    // ========== 周期记账模块 1-012-000-000 ==========
    /** 周期规则不存在 */
    public static final ErrorCode RECURRING_RULE_NOT_EXISTS = new ErrorCode(1_012_000_001, "周期规则不存在");
    /** 周期触发日设置不正确 */
    public static final ErrorCode RECURRING_RULE_DAY_INVALID = new ErrorCode(1_012_000_002, "周期触发日设置不正确");
    /** 钱包或分类与账本不匹配 */
    public static final ErrorCode RECURRING_RULE_WALLET_CATEGORY_MISMATCH = new ErrorCode(1_012_000_003, "钱包或分类与账本不匹配");

    // ========== AI 查询/洞察模块 1-013-000-000 ==========
    /** 未配置 AI（base-url/api-key/model 缺失） */
    public static final ErrorCode AI_QUERY_NOT_CONFIGURED = new ErrorCode(1_013_000_001, "AI 查询未配置");
    /** AI 查询功能未启用 */
    public static final ErrorCode AI_QUERY_NOT_ENABLED = new ErrorCode(1_013_000_002, "AI 查询功能未启用");
    /** AI 调用失败（超时/网络/非 2xx） */
    public static final ErrorCode AI_QUERY_CALL_FAIL = new ErrorCode(1_013_000_003, "AI 查询调用失败");
    /** AI 返回无法解析为合法 JSON */
    public static final ErrorCode AI_QUERY_PARSE_FAIL = new ErrorCode(1_013_000_004, "AI 查询返回解析失败");

    // ========== 愿望清单模块 1-014-000-000 ==========
    /** 愿望清单不存在 */
    public static final ErrorCode WISHLIST_NOT_EXISTS = new ErrorCode(1_014_000_001, "愿望清单不存在");
    /** 同一账本下愿望名称已存在 */
    public static final ErrorCode WISHLIST_NAME_EXISTS = new ErrorCode(1_014_000_002, "同一账本下愿望名称已存在");
    /** 已存金额不足，取款失败 */
    public static final ErrorCode WISHLIST_SAVED_INSUFFICIENT = new ErrorCode(1_014_000_003, "已存金额不足，取款失败");

    // ========== 数据备份模块 1-015-000-000 ==========
    /** 备份文件版本不支持 */
    public static final ErrorCode BACKUP_VERSION_UNSUPPORTED = new ErrorCode(1_015_000_001, "备份文件版本不支持");
    /** 备份文件格式不正确 */
    public static final ErrorCode BACKUP_FORMAT_INVALID = new ErrorCode(1_015_000_002, "备份文件格式不正确");
    /** 备份文件中的引用映射缺失 */
    public static final ErrorCode BACKUP_REFERENCE_MISSING = new ErrorCode(1_015_000_003, "备份文件中存在无法匹配的引用，导入已中止");
    /** 备份 ZIP 压缩包条目非法（路径穿越/重复/超限） */
    public static final ErrorCode BACKUP_ARCHIVE_INVALID = new ErrorCode(1_015_000_004, "备份压缩包条目不合法（含非法路径/重复条目/超限）");
    /** 备份附件文件缺失 */
    public static final ErrorCode BACKUP_ATTACHMENT_FILE_MISSING = new ErrorCode(1_015_000_005, "备份附件文件缺失，导出已中止");
    /** 备份附件文件过大（防压缩炸弹） */
    public static final ErrorCode BACKUP_ATTACHMENT_TOO_LARGE = new ErrorCode(1_015_000_006, "备份附件大小超限");
    /** 备份附件校验失败（大小/哈希与清单不一致） */
    public static final ErrorCode BACKUP_ATTACHMENT_CHECK_FAIL = new ErrorCode(1_015_000_007, "备份附件校验失败，导入已中止");
    /** 备份附件落盘失败 */
    public static final ErrorCode BACKUP_ATTACHMENT_WRITE_FAIL = new ErrorCode(1_015_000_008, "备份附件写入磁盘失败，导入已中止");
    /** 备份仅支持导入到新建空账本：目标账本已存在私有业务数据 */
    public static final ErrorCode BACKUP_TARGET_NOT_EMPTY = new ErrorCode(1_015_000_009, "仅支持导入到新建空账本：目标账本已存在数据，请新建空账本后重试");

    // ========== 账单附件模块 1-016-000-000 ==========
    /** 附件不存在 */
    public static final ErrorCode ATTACHMENT_NOT_EXISTS = new ErrorCode(1_016_000_001, "附件不存在");
    /** 附件文件为空 */
    public static final ErrorCode ATTACHMENT_FILE_EMPTY = new ErrorCode(1_016_000_002, "附件文件为空");
    /** 附件格式不支持 */
    public static final ErrorCode ATTACHMENT_FILE_FORMAT_UNSUPPORTED = new ErrorCode(1_016_000_003, "附件格式不支持，仅支持 jpg/jpeg/png/webp");
    /** 单账本附件数量超限 */
    public static final ErrorCode ATTACHMENT_COUNT_EXCEED = new ErrorCode(1_016_000_004, "单账单附件不能超过 9 张");
    /** 附件存储路径不合法（越出附件根目录） */
    public static final ErrorCode ATTACHMENT_PATH_INVALID = new ErrorCode(1_016_000_005, "附件存储路径不合法");
    /** 附件磁盘文件不存在 */
    public static final ErrorCode ATTACHMENT_FILE_MISSING = new ErrorCode(1_016_000_006, "附件文件不存在");

    // ========== AI 识图模块 1-017-000-000 ==========
    /** 未配置 AI 识图（api-key 缺失） */
    public static final ErrorCode AI_OCR_NOT_CONFIGURED = new ErrorCode(1_017_000_001, "AI 识图未配置");
    /** AI 识图功能未启用 */
    public static final ErrorCode AI_OCR_NOT_ENABLED = new ErrorCode(1_017_000_002, "AI 识图功能未启用");
    /** AI 识图调用失败（超时/网络/非 2xx） */
    public static final ErrorCode AI_OCR_CALL_FAIL = new ErrorCode(1_017_000_003, "AI 识图调用失败");
    /** AI 识图返回无法解析 */
    public static final ErrorCode AI_OCR_PARSE_FAIL = new ErrorCode(1_017_000_004, "AI 识图返回解析失败");
    /** 上传图片为空 */
    public static final ErrorCode AI_OCR_IMAGE_EMPTY = new ErrorCode(1_017_000_005, "上传图片不能为空");
    /** 图片格式不支持（仅支持 jpg/jpeg/png/webp） */
    public static final ErrorCode AI_OCR_IMAGE_FORMAT_UNSUPPORTED = new ErrorCode(1_017_000_006, "图片格式不支持，仅支持 jpg/png/webp");
    /** 上传图片大小超限（上限 5MB） */
    public static final ErrorCode AI_OCR_IMAGE_TOO_LARGE = new ErrorCode(1_017_000_007, "上传图片大小超限，最大支持 5MB");

    // ========== AI 净化打标模块 1-018-000-000 ==========
    /** 未配置 AI 净化（api-key 缺失） */
    public static final ErrorCode AI_PURIFY_NOT_CONFIGURED = new ErrorCode(1_018_000_001, "AI 净化未配置");
    /** AI 净化功能未启用 */
    public static final ErrorCode AI_PURIFY_NOT_ENABLED = new ErrorCode(1_018_000_002, "AI 净化功能未启用");
    /** AI 净化调用失败 */
    public static final ErrorCode AI_PURIFY_CALL_FAIL = new ErrorCode(1_018_000_003, "AI 净化调用失败");
    /** AI 净化返回解析失败 */
    public static final ErrorCode AI_PURIFY_PARSE_FAIL = new ErrorCode(1_018_000_004, "AI 净化返回解析失败");
    /** 净化写入账单不存在或不属于该账本 */
    public static final ErrorCode BILL_PURIFY_NOT_EXISTS = new ErrorCode(1_018_000_005, "净化账单不存在或不属于该账本");

    // ========== AI 一句话记账/多账本场景/周期发现模块 1-019-000-000 ==========
    /** 一句话记账文本无法解析出任何有效字段 */
    public static final ErrorCode AI_PARSE_BILL_EMPTY = new ErrorCode(1_019_000_001, "无法从记账文本解析出有效信息");
    /** 该账本无可选钱包（无法解析预填钱包） */
    public static final ErrorCode AI_PARSE_BILL_NO_WALLET = new ErrorCode(1_019_000_002, "该账本暂无可用钱包，请先创建钱包");
    /** 场景时间范围不正确（start>=end 或跨度超 366 天） */
    public static final ErrorCode AI_SCENE_RANGE_INVALID = new ErrorCode(1_019_000_003, "场景统计时间范围不正确");
    /** 周期发现回看窗口无 type1/2 收支记录 */
    public static final ErrorCode AI_RECURRING_NO_DATA = new ErrorCode(1_019_000_004, "回看窗口内无可用于周期发现的收支记录");

    // ========== Token Monitor 模块 1-020-000-000 ==========
    /** Token Monitor 功能未启用 */
    public static final ErrorCode TOKEN_MONITOR_NOT_ENABLED = new ErrorCode(1_020_000_001, "Token Monitor 监控功能未启用");
    /** Token Monitor 未配置或上游认证失败（base-url/上游认证缺失或非法；上游 401/403 也归此类，避免映射为登录 401） */
    public static final ErrorCode TOKEN_MONITOR_NOT_CONFIGURED = new ErrorCode(1_020_000_002, "Token Monitor 上游未配置或认证失败");
    /** Token Monitor 上游不可用（网络错误/超时/非 2xx） */
    public static final ErrorCode TOKEN_MONITOR_UPSTREAM_UNAVAILABLE = new ErrorCode(1_020_000_003, "Token Monitor 上游暂不可用，请稍后重试");
    /** Token Monitor 上游返回非法（非法 JSON/根结构/超限响应） */
    public static final ErrorCode TOKEN_MONITOR_RESPONSE_INVALID = new ErrorCode(1_020_000_004, "Token Monitor 上游返回数据非法");

}
