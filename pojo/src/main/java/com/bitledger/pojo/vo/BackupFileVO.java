package com.bitledger.pojo.vo;

import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillTag;
import com.bitledger.pojo.Budget;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.CategoryKeyword;
import com.bitledger.pojo.RecurringRule;
import com.bitledger.pojo.Tag;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.Wishlist;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 数据备份文件 根结构出参对象
 * <p>v1 为 JSON 备份：顶层 version=1/exportedAt/sourceLedgerName/data。
 * v2 为 ZIP 备份，压缩包根为 manifest.json，其结构与 v1 顶层一致但 version=2，
 * 额外含 attachments（附件元数据，不含 base64，附件二进制放 attachments/{序号}-{安全文件名}）
 * 与 dashboardCards（用户级卡片配置，不带 userId）。
 * <p>仅导入到新账本，不存 ledgerId（导入时统一覆写目标账本）；
 * 保留旧 id 仅用于文件内引用（parentId/billId/tagId/categoryId 等）。
 */
@Data
public class BackupFileVO implements Serializable {

    /**
     * 备份文件格式版本（v1=1，v2=2）
     */
    private Integer version;

    /**
     * 导出时间（yyyy-MM-dd HH:mm:ss）
     */
    private String exportedAt;

    /**
     * 源账本名称
     */
    private String sourceLedgerName;

    /**
     * 备份数据体
     */
    private BackupData data;

    /**
     * 附件元数据列表（仅 v2 使用；不含附件二进制，二进制放压缩包 attachments/ 固定条目）
     */
    private List<AttachmentMeta> attachments;

    /**
     * 首页数据卡片配置列表（仅 v2 使用；用户级配置，不带 userId）
     */
    private List<DashboardCardMeta> dashboardCards;

    /**
     * 附件元数据（v2 manifest 内使用；磁盘路径绝不出现在备份文件内）
     */
    @Data
    public static class AttachmentMeta implements Serializable {

        /**
         * 源附件编号（仅文件内引用用）
         */
        private Long sourceAttachmentId;

        /**
         * 源账单编号（导入时须重映射到目标账单）
         */
        private Long sourceBillId;

        /**
         * 原始文件名（仅展示/去重用，不参与磁盘路径）
         */
        private String fileName;

        /**
         * 压缩包内条目路径（attachments/{序号}-{安全文件名}）
         */
        private String archiveEntry;

        /**
         * 文件大小（字节）
         */
        private Long fileSize;

        /**
         * 文件 SHA-256（十六进制小写，导入/预览校验用）
         */
        private String sha256;
    }

    /**
     * 首页数据卡片配置元数据（用户级，不带 userId）
     */
    @Data
    public static class DashboardCardMeta implements Serializable {

        /**
         * 卡片编码（month_budget/month_expense/...）
         */
        private String cardCode;

        /**
         * 是否启用（0否 1是）
         */
        private Integer enabled;

        /**
         * 排序（越小越靠前）
         */
        private Integer sort;
    }

    /**
     * 备份数据体：各实体 List
     */
    @Data
    public static class BackupData implements Serializable {

        /**
         * 钱包列表
         */
        private List<Wallet> wallets;

        /**
         * 分类列表（仅账本私有分类，预置分类 ledgerId=0 不备份）
         */
        private List<Category> categories;

        /**
         * 账单列表
         */
        private List<Bill> bills;

        /**
         * 预算列表
         */
        private List<Budget> budgets;

        /**
         * 标签列表
         */
        private List<Tag> tags;

        /**
         * 账单标签关联列表
         */
        private List<BillTag> billTags;

        /**
         * 分类关键词映射列表
         */
        private List<CategoryKeyword> categoryKeywords;

        /**
         * 周期记账规则列表
         */
        private List<RecurringRule> recurringRules;

        /**
         * 愿望清单列表
         */
        private List<Wishlist> wishlists;

    }

}
