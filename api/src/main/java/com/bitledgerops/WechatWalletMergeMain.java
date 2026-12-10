package com.bitledgerops;

import com.bitledger.Application;
import com.bitledger.config.WechatWalletMergeProperties;
import com.bitledger.pojo.vo.WechatWalletMergePreviewVO;
import com.bitledger.service.WechatWalletMergeService;
import com.bitledger.utils.ServiceException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 微信钱包一次性合并迁移的受控离线入口（无 HTTP、无普通定时任务、无新权限或长期秘密）。
 * <p>位于 {@code com.bitledger} 扫描包之外，正常 {@link Application} 启动不会注册本入口。
 * <p>用法（仅部署运维在确认 owner 授权、只读预览审阅与写入暂停前置后执行）：
 * <pre>
 *   java -Dloader.main=com.bitledgerops.WechatWalletMergeMain \
 *        -cp api-1.0.0-SNAPSHOT.jar org.springframework.boot.loader.PropertiesLauncher \
 *        --op=preview
 *   java -Dloader.main=com.bitledgerops.WechatWalletMergeMain \
 *        -cp api-1.0.0-SNAPSHOT.jar org.springframework.boot.loader.PropertiesLauncher \
 *        --op=apply --sha=&lt;已审阅的只读预览 SHA-256&gt;
 * </pre>
 * 需显式开启 {@code bitledger.wechat-wallet-merge.enabled=true}，并为 apply 配置
 * {@code bitledger.wechat-wallet-merge.expected-preview-sha256}。
 * <p>只输出账本编号、动作、计数、布尔状态、摘要与阻断原因码；不输出余额、钱包名称、账单备注或任何账号信息。
 */
@SpringBootApplication
@ComponentScan(basePackages = "com.bitledger",
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = Application.class))
@MapperScan("com.bitledger.mapper")
public class WechatWalletMergeMain implements ApplicationRunner {

    @Resource
    private WechatWalletMergeService wechatWalletMergeService;

    @Resource
    private WechatWalletMergeProperties properties;

    @Resource
    private ObjectMapper objectMapper;

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(WechatWalletMergeMain.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setDefaultProperties(Map.of(
                "spring.autoconfigure.exclude",
                "com.github.xiaoymin.knife4j.spring.configuration.Knife4jAutoConfiguration"));
        application.run(args);
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        String op = first(args, "op");
        if (op == null || op.isBlank()) {
            // 允许仅用于隔离性检查的空启动（不执行任何业务）。
            return;
        }
        if (!properties.isEnabled()) {
            throw new IllegalStateException("wallet-merge disabled: bitledger.wechat-wallet-merge.enabled=false");
        }
        try {
            if ("preview".equals(op)) {
                WechatWalletMergePreviewVO preview = wechatWalletMergeService.preview();
                System.out.println(objectMapper.writeValueAsString(toOutput("preview", preview)));
                return;
            }
            if ("apply".equals(op)) {
                String sha = first(args, "sha");
                WechatWalletMergePreviewVO applied = wechatWalletMergeService.apply(sha);
                System.out.println(objectMapper.writeValueAsString(toOutput("apply", applied)));
                return;
            }
            throw new IllegalStateException("unsupported --op (expect preview|apply)");
        } catch (ServiceException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "error");
            out.put("op", op);
            out.put("code", e.getCode());
            out.put("message", e.getMessage());
            System.err.println(objectMapper.writeValueAsString(out));
            throw new IllegalStateException("wallet merge rejected");
        }
    }

    private Map<String, Object> toOutput(String op, WechatWalletMergePreviewVO preview) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "ok");
        out.put("op", op);
        out.put("ready", preview.isReady());
        out.put("sha", preview.getPlanSha256());
        out.put("blockers", preview.getBlockers());
        List<Map<String, Object>> ledgers = new ArrayList<>();
        for (WechatWalletMergePreviewVO.LedgerPreview ledger : preview.getLedgers()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("ledgerId", String.valueOf(ledger.getLedgerId()));
            item.put("action", ledger.getAction());
            item.put("stateSafe", ledger.isStateSafe());
            item.put("journalSafe", ledger.isJournalSafe());
            item.put("ordinary", ledger.getOrdinaryCount());
            item.put("refund", ledger.getRefundCount());
            item.put("transferMain", ledger.getTransferMainLinkCount());
            item.put("transferRelated", ledger.getTransferRelatedLinkCount());
            item.put("selfPairKept", ledger.getTransferSelfPairCount());
            item.put("debtMain", ledger.getDebtMainCount());
            item.put("recurring", ledger.getRecurringRuleCount());
            item.put("draftsListed", ledger.getLiveDraftCount());
            ledgers.add(item);
        }
        out.put("ledgers", ledgers);
        return out;
    }

    private static String first(ApplicationArguments args, String name) {
        return args.containsOption(name) && !args.getOptionValues(name).isEmpty()
                ? args.getOptionValues(name).get(0) : null;
    }
}
