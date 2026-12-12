package com.bitledger.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bitledger.service.impl.AuthAuditLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 认证审计事件：字段完整、脱敏（控制字符/超长截断），不含密码或令牌。
 */
class AuthAuditLoggerTest {

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private AuthAuditLogger auditLogger;

    @BeforeEach
    void setUp() {
        logger = (Logger) LoggerFactory.getLogger(AuthAuditLogger.LOGGER_NAME);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        auditLogger = new AuthAuditLogger();
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        appender.stop();
    }

    private String lastMessage() {
        assertEquals(1, appender.list.size());
        return appender.list.get(0).getFormattedMessage();
    }

    @Test
    void loginSuccess_recordsEventUserAndIp_withoutSecrets() {
        auditLogger.loginSuccess(7L, "alice", "1.2.3.4");

        String message = lastMessage();
        assertTrue(message.contains("event=LOGIN_SUCCESS"));
        assertTrue(message.contains("result=SUCCESS"));
        assertTrue(message.contains("userId=7"));
        assertTrue(message.contains("username=alice"));
        assertTrue(message.contains("ip=1.2.3.4"));
        assertFalse(message.toLowerCase().contains("password"));
        assertFalse(message.toLowerCase().contains("token"));
        assertFalse(message.contains("\n"));
    }

    @Test
    void loginFailure_recordsReasonCode_andSanitizesUsername() {
        auditLogger.loginFailure("ali\nce", "1.2.3.4", 1006000002);

        String message = lastMessage();
        assertTrue(message.contains("event=LOGIN_FAIL"));
        assertTrue(message.contains("result=FAIL"));
        assertTrue(message.contains("username=ali_ce"));
        assertTrue(message.contains("reason=1006000002"));
        assertFalse(message.contains("\n"));
    }

    @Test
    void loginFailure_truncatesLongUsername() {
        auditLogger.loginFailure("a".repeat(100), "1.2.3.4", 1006000002);

        String message = lastMessage();
        assertTrue(message.contains("username=" + "a".repeat(64) + " "));
        assertFalse(message.contains("a".repeat(65)));
    }

    @Test
    void rateLimited_recordsRejectEvent_withoutAccountExistenceHint() {
        auditLogger.rateLimited("ghost", "1.2.3.4");

        String message = lastMessage();
        assertTrue(message.contains("event=LOGIN_RATE_LIMITED"));
        assertTrue(message.contains("result=REJECT"));
        assertFalse(message.contains("不存在"));
    }

    @Test
    void blankValues_areRenderedAsDash() {
        auditLogger.loginFailure(" ", null, 1006000002);

        String message = lastMessage();
        assertTrue(message.contains("username=-"));
        assertTrue(message.contains("ip=-"));
    }

}
