package com.bitledgerops;

import com.bitledger.Application;
import com.bitledger.config.BillBatchProperties;
import com.bitledger.pojo.bo.RewardPermitIssueSpec;
import com.bitledger.pojo.vo.RewardPermitResult;
import com.bitledger.service.impl.RewardPermitService;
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

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本机受控运维入口（离线 runner）：显式运行、无 HTTP、无普通定时任务、无新权限或长期秘密。
 * <p>位于 {@code com.bitledger} 扫描包之外，正常 {@link Application} 启动不会注册本入口。
 * <p>用法（仅部署运维在确认 owner 授权后执行）：
 * <pre>
 *   java -Dloader.main=com.bitledgerops.RewardPermitIssueMain \
 *        -cp api-1.0.0-SNAPSHOT.jar org.springframework.boot.loader.PropertiesLauncher \
 *        --op=issue --spec=/path/permit-spec.json
 *   java -Dloader.main=com.bitledgerops.RewardPermitIssueMain \
 *        -cp api-1.0.0-SNAPSHOT.jar org.springframework.boot.loader.PropertiesLauncher \
 *        --op=revoke --permit-id=123 --auth-ref=&lt;owner 授权标识&gt;
 * </pre>
 * 需显式开启 {@code bitledger.bill-batch.permit-issue-enabled=true}（或 ENV）。
 * 只输出许可/草稿编号、版本、摘要、行数与程序金额，不输出交易号、备注或凭据。
 */
@SpringBootApplication
@ComponentScan(basePackages = "com.bitledger",
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = Application.class))
@MapperScan("com.bitledger.mapper")
public class RewardPermitIssueMain implements ApplicationRunner {

    @Resource
    private BillBatchProperties billBatchProperties;

    @Resource
    private RewardPermitService rewardPermitService;

    @Resource
    private ObjectMapper objectMapper;

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(RewardPermitIssueMain.class);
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
        if (!billBatchProperties.isPermitIssueEnabled()) {
            throw new IllegalStateException("permit-issue disabled: bitledger.bill-batch.permit-issue-enabled=false");
        }
        try {
            if ("issue".equals(op)) {
                String specPath = first(args, "spec");
                if (specPath == null || specPath.isBlank()) {
                    throw new IllegalStateException("missing --spec=<path>");
                }
                RewardPermitIssueSpec spec = objectMapper.readValue(new File(specPath), RewardPermitIssueSpec.class);
                RewardPermitResult result = rewardPermitService.issue(spec);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", "ok");
                out.put("op", "issue");
                out.put("permitId", String.valueOf(result.getPermitId()));
                out.put("derivedBatchId", String.valueOf(result.getDerivedBatchId()));
                out.put("version", result.getVersion());
                out.put("contentHash", result.getContentHash());
                out.put("rowCount", result.getRowCount());
                out.put("totalAmount", result.getTotalAmount() == null ? null : result.getTotalAmount().toPlainString());
                out.put("expiresTime", String.valueOf(result.getExpiresTime()));
                System.out.println(objectMapper.writeValueAsString(out));
                return;
            }
            if ("revoke".equals(op)) {
                String permitId = first(args, "permit-id");
                String authRef = first(args, "auth-ref");
                if (permitId == null || permitId.isBlank()) {
                    throw new IllegalStateException("missing --permit-id=<id>");
                }
                rewardPermitService.revoke(Long.parseLong(permitId.trim()), authRef);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("status", "ok");
                out.put("op", "revoke");
                out.put("permitId", permitId.trim());
                System.out.println(objectMapper.writeValueAsString(out));
                return;
            }
            throw new IllegalStateException("unsupported --op (expect issue|revoke)");
        } catch (ServiceException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "error");
            out.put("code", e.getCode());
            out.put("message", e.getMessage());
            System.err.println(objectMapper.writeValueAsString(out));
            throw new IllegalStateException("permit operation rejected");
        }
    }

    private static String first(ApplicationArguments args, String name) {
        return args.containsOption(name) && !args.getOptionValues(name).isEmpty()
                ? args.getOptionValues(name).get(0) : null;
    }
}
