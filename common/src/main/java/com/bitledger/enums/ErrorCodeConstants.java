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
    /** 该钱包已被本方案归档，不能再写入、重新启用、改名或删除 */
    public static final ErrorCode WALLET_ARCHIVED = new ErrorCode(1_001_000_007, "该钱包已被本方案归档，不能再写入、重新启用、改名或删除");

    // ========== 账本模块 1-002-000-000 ==========
    /** 账本不存在 */
    public static final ErrorCode LEDGER_NOT_EXISTS = new ErrorCode(1_002_000_001, "账本不存在");
    /** 账本名称已存在 */
    public static final ErrorCode LEDGER_NAME_EXISTS = new ErrorCode(1_002_000_002, "账本名称已存在");
    /** 该账本下存在钱包或账单，不能删除 */
    public static final ErrorCode LEDGER_HAS_DATA = new ErrorCode(1_002_000_003, "该账本下存在钱包或账单，不能删除");
    /** 账本顺序已变化（并发修改或页面顺序过时），请刷新后重试 */
    public static final ErrorCode LEDGER_ORDER_CONFLICT = new ErrorCode(1_002_000_004, "账本顺序已变化，请刷新后重试");
    /** 账本范围无效（空自选、重复、停用、不存在或不属于当前用户统一按此拒绝，不暴露归属） */
    public static final ErrorCode LEDGER_SCOPE_INVALID = new ErrorCode(1_002_000_005, "账本范围无效，请刷新后重试");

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
    /** 一级分类与全局预置分类（同类型）重名 */
    public static final ErrorCode CATEGORY_PRESET_NAME_CONFLICT = new ErrorCode(1_003_000_007, "一级分类名称与全局预置分类（同类型）冲突，请使用其他名称");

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
    /** 批量删除账单：账单编号重复，整批拒绝 */
    public static final ErrorCode BILL_BATCH_DUPLICATE_ID = new ErrorCode(1_004_000_014, "批量删除账单编号重复，整批失败");
    /** 批量删除账单：账单数量超限 */
    public static final ErrorCode BILL_BATCH_SIZE_EXCEED = new ErrorCode(1_004_000_015, "批量删除账单数量超限，单次最多 100 条");
    /** 批量删除账单：批次中含无法删除的账单（不存在/跨账本/特殊类型/退款链），整批失败 */
    public static final ErrorCode BILL_BATCH_DELETE_INVALID = new ErrorCode(1_004_000_016, "批次中存在无法删除的账单，整批失败");
    /** 批量改分类：账单编号重复，整批失败 */
    public static final ErrorCode BILL_BATCH_CATEGORY_DUPLICATE_ID = new ErrorCode(1_004_000_017, "批量改分类账单编号重复，整批失败");
    /** 批量改分类：账单数量超限 */
    public static final ErrorCode BILL_BATCH_CATEGORY_SIZE_EXCEED = new ErrorCode(1_004_000_018, "批量改分类账单数量超限，单次最多 100 条");
    /** 批量改分类：批次账单类型混合或含特殊类型，整批失败 */
    public static final ErrorCode BILL_BATCH_CATEGORY_TYPE_MIXED = new ErrorCode(1_004_000_019, "批量改分类仅支持同类型收支账单（支出/收入），整批失败");
    /** 批量改分类：目标分类不存在、已删除、不可用或与账单账本/类型不符，整批失败 */
    public static final ErrorCode BILL_BATCH_CATEGORY_INVALID = new ErrorCode(1_004_000_020, "目标分类不可用或与账单账本/类型不符，整批失败");
    /** 批量改分类：批次中存在不属于当前账本的账单，整批失败 */
    public static final ErrorCode BILL_BATCH_CATEGORY_LEDGER_MISMATCH = new ErrorCode(1_004_000_021, "批次中存在不属于当前账本的账单，整批失败");
    /** 批量改分类：单条账单更新影响行数异常（不存在/跨账本/已删除），整批失败 */
    public static final ErrorCode BILL_BATCH_CATEGORY_UPDATE_FAILED = new ErrorCode(1_004_000_022, "批量改分类账单更新失败，整批失败");
    /** 新多账本账单流的筛选项不属于当前账本范围 */
    public static final ErrorCode BILL_SCOPE_FILTER_INVALID = new ErrorCode(1_004_000_023, "范围不包含此筛选，请清除");

    // ========== 统计模块 1-005-000-000 ==========
    /** 统计时间范围不正确 */
    public static final ErrorCode STATS_TIME_RANGE_INVALID = new ErrorCode(1_005_000_001, "统计时间范围不正确");
    /** 统计粒度不正确 */
    public static final ErrorCode STATS_GRANULARITY_INVALID = new ErrorCode(1_005_000_002, "统计粒度不正确");
    /** 统计条数不正确 */
    public static final ErrorCode STATS_LIMIT_INVALID = new ErrorCode(1_005_000_003, "统计条数不正确，仅支持 1~10");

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
    /** 用户昵称不合法（去除首尾空白后须为 1 至 32 个字符） */
    public static final ErrorCode USER_NICKNAME_INVALID = new ErrorCode(1_006_000_014, "昵称不能为空且不能超过 32 个字符");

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

    // ========== 普通登录会话模块 1-006-002-000 ==========
    /** 普通登录会话无效/已过期/已锁定（需重新密码或设备验证） */
    public static final ErrorCode LOGIN_SESSION_INVALID = new ErrorCode(1_006_002_001, "登录会话已失效，请重新登录");
    /** 请求来源不被允许（Origin/CSRF 校验失败） */
    public static final ErrorCode LOGIN_SESSION_ORIGIN_NOT_ALLOWED = new ErrorCode(1_006_002_002, "请求来源不被允许");
    /** 会话存储不可用（Redis 不可用，可重试；不泄漏底层异常） */
    public static final ErrorCode LOGIN_SESSION_STORE_UNAVAILABLE = new ErrorCode(1_006_002_003, "登录会话服务暂不可用，请稍后重试");
    /** 普通登录会话恢复功能未启用 */
    public static final ErrorCode LOGIN_SESSION_DISABLED = new ErrorCode(1_006_002_004, "登录会话恢复功能未启用");

    // ========== 密码登录失败限流 1-006-003-000 ==========
    /** 窗口内登录失败次数过多（账号或 IP 维度，文案刻意不区分账号是否存在） */
    public static final ErrorCode LOGIN_RATE_LIMITED = new ErrorCode(1_006_003_001, "失败次数过多，请 {} 分钟后再试");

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

    // ========== MCP 只读授权模块 1-021-000-000 ==========
    /** MCP 服务未启用（bitledger.mcp.enabled=false 时创建/使用授权被拒绝） */
    public static final ErrorCode MCP_NOT_ENABLED = new ErrorCode(1_021_000_001, "MCP 服务未启用");
    /** MCP 授权 Token 无效或已失效（不存在/已撤销/已过期/账号禁用） */
    public static final ErrorCode MCP_TOKEN_INVALID = new ErrorCode(1_021_000_002, "MCP 授权 Token 无效或已失效");
    /** MCP 授权作用域不合法（新签只接受 read / write 两档；旧 9 种 scope 仅保留既有 Token 执行兼容） */
    public static final ErrorCode MCP_SCOPE_INVALID = new ErrorCode(1_021_000_003, "MCP 授权作用域不合法");
    /** 账本不在授权范围内（Token 绑定账本之外） */
    public static final ErrorCode MCP_LEDGER_FORBIDDEN = new ErrorCode(1_021_000_004, "账本不在授权范围内");
    /** 授权不存在或已撤销 */
    public static final ErrorCode MCP_TOKEN_NOT_EXISTS = new ErrorCode(1_021_000_005, "授权不存在或已撤销");
    /** 当前授权作用域不允许调用该工具 */
    public static final ErrorCode MCP_SCOPE_FORBIDDEN = new ErrorCode(1_021_000_006, "当前授权作用域不允许调用该工具");
    /** 自主导入授权缺少显式风险同意 */
    public static final ErrorCode MCP_SCOPE_CONSENT_REQUIRED = new ErrorCode(1_021_000_007, "自主导入授权必须显式勾选风险同意");
    /** 自主导入能力未启用（独立开关关闭时不得创建/执行金融授权） */
    public static final ErrorCode MCP_AUTONOMOUS_DISABLED = new ErrorCode(1_021_000_008, "自主导入能力未启用");
    /** 金融提交结果不确定（可能已执行，禁止声称未入账） */
    public static final ErrorCode MCP_COMMIT_RESULT_UNKNOWN =
            new ErrorCode(1_021_000_009, "提交结果不确定：可能已执行，请站内查看批次回执，勿新建批次重复提交");

    /** 精确选集快速入账未启用 */
    public static final ErrorCode MCP_FAST_APPLY_DISABLED =
            new ErrorCode(1_021_000_010, "精确选集快速入账未启用");

    /** UNKNOWN_TYPE 例外入账未启用 */
    public static final ErrorCode MCP_UNKNOWN_TYPE_EXCEPTION_DISABLED =
            new ErrorCode(1_021_000_011, "UNKNOWN_TYPE 例外入账未启用");

    /** 精确选集入账结果不确定 */
    public static final ErrorCode MCP_APPLY_RESULT_UNKNOWN =
            new ErrorCode(1_021_000_012, "入账结果不确定：可能已执行，请用同一 requestKey 查询批次回执，勿换键重试");

    /** 历史备注修复未启用（独立开关关闭或未配置批准清单摘要） */
    public static final ErrorCode MCP_REMARK_REPAIR_DISABLED =
            new ErrorCode(1_021_000_013, "历史备注修复未启用或未配置已批准清单");

    /** 历史备注修复授权必须且只能绑定一个账本 */
    public static final ErrorCode MCP_REMARK_REPAIR_SINGLE_LEDGER =
            new ErrorCode(1_021_000_014, "历史备注修复授权必须且只能绑定一个账本");

    /** 历史备注修复授权有效期超限（短期授权） */
    public static final ErrorCode MCP_REMARK_REPAIR_EXPIRY_INVALID =
            new ErrorCode(1_021_000_015, "历史备注修复授权为短期授权，有效天数不能超过 7 天");

    /** 本地整理结构化直接入账未启用（独立开关关闭时不得创建/执行） */
    public static final ErrorCode MCP_STRUCTURED_DISABLED =
            new ErrorCode(1_021_000_016, "本地整理结构化直接入账未启用");

    /** MCP 读写授权（总闸）未启用：阻断 write 签发与新旧 MCP 金融写/草稿写/备注修复执行 */
    public static final ErrorCode MCP_WRITE_DISABLED =
            new ErrorCode(1_021_000_017, "MCP 读写授权未启用（MCP_WRITE_ENABLED 关闭）");

    /** 两档签发必须显式声明备注出站开关（缺失时失败关闭，避免旧客户端静默签发） */
    public static final ErrorCode MCP_INCLUDE_REMARK_REQUIRED =
            new ErrorCode(1_021_000_018, "MCP 授权必须显式声明备注出站开关（includeRemark）");

    /** 受限补录未启用（独立开关关闭、未配置清单或清单摘要为空） */
    public static final ErrorCode MCP_RESTRICTED_COMMIT_DISABLED =
            new ErrorCode(1_021_000_019, "受限补录未启用或未配置已批准清单");

    /** 已批准受限补录清单校验未通过或证据不足（整批拒绝，未写入） */
    public static final ErrorCode MCP_RESTRICTED_COMMIT_REJECTED =
            new ErrorCode(1_021_000_020, "已批准受限补录清单校验未通过或证据不足，整批拒绝，未写入");

    // ========== 批量账单草稿模块 1-022-000-000 ==========
    /** 批量账单文件为空 */
    public static final ErrorCode BILL_BATCH_FILE_EMPTY = new ErrorCode(1_022_000_001, "批量账单文件不能为空");
    /** 批量账单文件超限 */
    public static final ErrorCode BILL_BATCH_FILE_TOO_LARGE = new ErrorCode(1_022_000_002, "批量账单文件超过 1MiB 上限");
    /** 批量账单格式不支持 */
    public static final ErrorCode BILL_BATCH_FORMAT_UNSUPPORTED = new ErrorCode(1_022_000_003, "批量账单文件格式不支持");
    /** 批量账单解析失败 */
    public static final ErrorCode BILL_BATCH_PARSE_FAIL = new ErrorCode(1_022_000_004, "批量账单解析失败");
    /** 批量账单行数超限 */
    public static final ErrorCode BILL_BATCH_ROW_LIMIT = new ErrorCode(1_022_000_005, "批量账单超过 2000 行上限");
    /** 批量账单单文本超限 */
    public static final ErrorCode BILL_BATCH_TEXT_TOO_LONG = new ErrorCode(1_022_000_006, "批量账单单文本超过 512 字符上限");
    /** 批量账单不存在 */
    public static final ErrorCode BILL_BATCH_NOT_EXISTS = new ErrorCode(1_022_000_007, "批量账单不存在");
    /** 批量账单版本已过期 */
    public static final ErrorCode BILL_BATCH_VERSION_STALE = new ErrorCode(1_022_000_008, "批量账单版本已过期，请刷新后重试");
    /** 批量账单草稿已过期 */
    public static final ErrorCode BILL_BATCH_EXPIRED = new ErrorCode(1_022_000_009, "批量账单草稿已过期，不能继续使用");
    /** 批量账单状态不允许 */
    public static final ErrorCode BILL_BATCH_STATUS_INVALID = new ErrorCode(1_022_000_010, "批量账单当前状态不允许该操作");
    /** 来源账户别名不合法 */
    public static final ErrorCode BILL_BATCH_SOURCE_ALIAS_INVALID = new ErrorCode(1_022_000_011, "来源账户别名不能为空且不能超过 64 个字符");
    /** 上传幂等键冲突（同键异内容） */
    public static final ErrorCode BILL_BATCH_REQUEST_CONFLICT = new ErrorCode(1_022_000_012, "同一上传请求键对应了不同文件内容");
    /** 草稿行不存在或不属于该批次 */
    public static final ErrorCode BILL_BATCH_ROW_INVALID = new ErrorCode(1_022_000_013, "草稿行不存在或不属于该批次");
    /** 分类不合法 */
    public static final ErrorCode BILL_BATCH_ROW_CATEGORY_INVALID = new ErrorCode(1_022_000_014, "分类不存在、不属于该账本或类型不匹配");
    /** 钱包不合法 */
    public static final ErrorCode BILL_BATCH_ROW_WALLET_INVALID = new ErrorCode(1_022_000_015, "钱包不存在或不属于该账本");
    /** 来源重复 */
    public static final ErrorCode BILL_BATCH_SOURCE_DUPLICATE = new ErrorCode(1_022_000_016, "该来源交易已提交过，不能重复入账");
    /** 没有可提交行 */
    public static final ErrorCode BILL_BATCH_NOTHING_READY = new ErrorCode(1_022_000_017, "当前没有可提交的 ready 行");
    /** 草稿权限不足 */
    public static final ErrorCode BILL_BATCH_FORBIDDEN = new ErrorCode(1_022_000_018, "没有批量草稿权限");
    /** prepare 幂等键冲突 */
    public static final ErrorCode BILL_BATCH_PREPARE_CONFLICT = new ErrorCode(1_022_000_019, "同一 prepare 请求键对应了不同建议内容");
    /** 确认内容已变化 */
    public static final ErrorCode BILL_BATCH_CONFIRM_HASH_STALE = new ErrorCode(1_022_000_020, "批量账单内容已变化，请刷新后重新确认");
    /** 没有识别到交易行 */
    public static final ErrorCode BILL_BATCH_NO_TRANSACTION = new ErrorCode(1_022_000_021, "没有识别到可处理的交易行");
    /** 批量账单能力未启用 */
    public static final ErrorCode BILL_BATCH_DISABLED = new ErrorCode(1_022_000_022, "批量账单功能未启用");

    /** 存在未显式指定的 ready 行，整次拒绝 */
    public static final ErrorCode BILL_BATCH_APPLY_SELECTION_INCOMPLETE =
            new ErrorCode(1_022_000_023, "存在未指定的可提交行：{}；请显式包含或先排除后重试");

    /** 同一 apply 请求键对应了不同选内容 */
    public static final ErrorCode BILL_BATCH_APPLY_REQUEST_CONFLICT =
            new ErrorCode(1_022_000_024, "同一 apply 请求键对应了不同选集内容");

    /** 该批次已完成一次 apply，新请求键不得再次写入 */
    public static final ErrorCode BILL_BATCH_APPLY_ALREADY_DONE =
            new ErrorCode(1_022_000_025, "该批次已完成一次精确选集入账，请用原 requestKey 查询回执，勿换键重写");

    /** 未找到该批次的精确选集回执 */
    public static final ErrorCode BILL_BATCH_APPLY_RECEIPT_NOT_FOUND =
            new ErrorCode(1_022_000_026, "该批次没有匹配的精确选集回执");

    /** 精确选集请求键缺失或超长 */
    public static final ErrorCode BILL_BATCH_APPLY_REQUEST_KEY_REQUIRED =
            new ErrorCode(1_022_000_027, "精确选集入账必须提供 1~64 字符的 requestKey");

    /** 精确选集回执超出批次存储上限（整批回滚，不截断） */
    public static final ErrorCode BILL_BATCH_APPLY_RECEIPT_TOO_LARGE =
            new ErrorCode(1_022_000_028, "精确选集回执超出批次存储上限，整批已回滚；请拆分批次后重试");

    /** 历史备注修复清单不合法（标识/指纹/备注格式或选集不满足约束） */
    public static final ErrorCode BILL_REMARK_REPAIR_MANIFEST_INVALID =
            new ErrorCode(1_022_000_029, "备注修复清单不合法：标识、来源指纹或备注格式不满足约束");

    /** 历史备注修复清单与已批准摘要不一致（整批拒绝，不写入任何行） */
    public static final ErrorCode BILL_REMARK_REPAIR_MANIFEST_MISMATCH =
            new ErrorCode(1_022_000_030, "备注修复清单与已批准摘要不一致，整批拒绝");

    /** 同一 requestKey 对应了不同的本地整理内容（或已被其它来源批次占用） */
    public static final ErrorCode BILL_BATCH_STRUCTURED_REQUEST_CONFLICT =
            new ErrorCode(1_022_000_031, "同一 requestKey 对应了不同的本地整理内容");

    /** 一次性奖励许可签发入口未启用 */
    public static final ErrorCode BILL_BATCH_PERMIT_DISABLED =
            new ErrorCode(1_022_000_032, "一次性奖励许可功能未启用");

    /** 许可缺失/已消费/已撤销/已过期或与请求、批次、Token 不匹配 */
    public static final ErrorCode BILL_BATCH_PERMIT_INVALID =
            new ErrorCode(1_022_000_033, "许可不存在、已消费、已撤销、已过期或与请求/批次/Token 不匹配");

    /** 许可选集行不满足不可变绑定或来源去重条件，整批未写入 */
    public static final ErrorCode BILL_BATCH_PERMIT_ROW_REJECTED =
            new ErrorCode(1_022_000_034, "许可选集行不满足不可变绑定或来源去重条件，整批未写入");

    /** 签发原件/来源批次校验不通过（摘要、状态、版本、行字段或结构化证据不一致） */
    public static final ErrorCode BILL_BATCH_PERMIT_SOURCE_MISMATCH =
            new ErrorCode(1_022_000_035, "签发原件或来源批次校验不通过");

    /** 加密 PDF 不允许在服务端解密 */
    public static final ErrorCode BILL_BATCH_PDF_ENCRYPTED =
            new ErrorCode(1_022_000_036, "PDF 已加密，无法解析；请提供未加密的文本版对账单");

    /** PDF 页数超过有限解析范围 */
    public static final ErrorCode BILL_BATCH_PDF_TOO_MANY_PAGES =
            new ErrorCode(1_022_000_037, "PDF 页数超过本地解析上限（40 页）");

    /** PDF 文本量超过安全上限 */
    public static final ErrorCode BILL_BATCH_PDF_TOO_LARGE_TEXT =
            new ErrorCode(1_022_000_038, "PDF 文本量超过安全上限");

    /** 有文本但不是已支持的银行对账单表头 */
    public static final ErrorCode BILL_BATCH_PDF_TEMPLATE_UNSUPPORTED =
            new ErrorCode(1_022_000_039, "PDF 有文本但未识别到已支持的银行对账单表头；请提供浦发文本表格 PDF 或人工核对材料");

    /** PDF 结构损坏/无法读取 */
    public static final ErrorCode BILL_BATCH_PDF_PARSE_FAIL =
            new ErrorCode(1_022_000_040, "PDF 无法读取或结构损坏");

    /** PDF 文件字节数超过 5MiB */
    public static final ErrorCode BILL_BATCH_PDF_FILE_TOO_LARGE =
            new ErrorCode(1_022_000_041, "PDF 文件超过 5MiB 上限");

    /** PDF 单页文本超过安全上限 */
    public static final ErrorCode BILL_BATCH_PDF_PAGE_TEXT_TOO_LONG =
            new ErrorCode(1_022_000_042, "PDF 单页文本超过安全上限");

    /** PDF 单页交易行超过上限 */
    public static final ErrorCode BILL_BATCH_PDF_PAGE_ROW_LIMIT =
            new ErrorCode(1_022_000_043, "PDF 单页交易行超过 600 行上限");

    /** 上传同源核查候选过多/命中多条，无法在有限范围内确认身份 */
    public static final ErrorCode BILL_BATCH_SOURCE_IDENTITY_AMBIGUOUS =
            new ErrorCode(1_022_000_044, "来源身份候选过多或同源关联不唯一，无法自动确认；已释放事务，请人工核对");

    // ========== 微信钱包一次性合并迁移模块 1-023-000-000 ==========
    /** 合并迁移未启用或未配置已批准预览摘要（fail-closed） */
    public static final ErrorCode WALLET_MERGE_DISABLED =
            new ErrorCode(1_023_000_001, "钱包合并迁移未启用或未配置已批准预览摘要");
    /** 当前只读预览与已批准摘要不一致（状态已变化），整次中止 */
    public static final ErrorCode WALLET_MERGE_PREVIEW_MISMATCH =
            new ErrorCode(1_023_000_002, "钱包合并预览与已批准摘要不一致，整次中止");
    /** 合并前钱包/账本/类型/分组/币种/状态不符合批准清单 */
    public static final ErrorCode WALLET_MERGE_STATE_INVALID =
            new ErrorCode(1_023_000_003, "钱包合并前状态不符合批准清单（账本/类型/分组/币种/状态），整次中止");
    /** 账单引用存在跨账本、自循环、错误债务端口或未知类型，整次中止 */
    public static final ErrorCode WALLET_MERGE_JOURNAL_INVALID =
            new ErrorCode(1_023_000_004, "账单引用存在跨账本、自循环、错误债务端口或未知类型，整次中止");
    /** 合并影响行数与预览不一致，事务已回滚 */
    public static final ErrorCode WALLET_MERGE_AFFECTED_MISMATCH =
            new ErrorCode(1_023_000_005, "钱包合并影响行数与预览不一致，事务已回滚");

}
