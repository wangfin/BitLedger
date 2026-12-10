package com.bitledger.controller;

import com.bitledger.config.GlobalExceptionHandler;
import com.bitledger.config.GlobalResponseAdvice;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.LedgerReorderBO;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceExceptionUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 账本整组排序真实 MVC 绑定、校验、响应包装与冲突码契约测试（Service 为 mock，不连接数据库）。
 */
class LedgerReorderControllerTest {

    private MockMvc mvc;
    private LedgerService ledgerService;
    private ObjectMapper objectMapper;
    private LocalValidatorFactoryBean validatorFactory;

    private static final String VALID_BODY = "{\"expected\":["
            + "{\"id\":\"2092527587194163240\",\"sort\":1},"
            + "{\"id\":\"2092527587194163241\",\"sort\":2}],"
            + "\"order\":[\"2092527587194163241\",\"2092527587194163240\"]}";

    @BeforeEach
    void setUp() throws Exception {
        ledgerService = mock(LedgerService.class);
        LedgerController controller = new LedgerController();
        inject(controller, "ledgerService", ledgerService);
        objectMapper = new ObjectMapper();
        validatorFactory = new LocalValidatorFactoryBean();
        validatorFactory.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalResponseAdvice(), new GlobalExceptionHandler())
                .setValidator(validatorFactory)
                .build();
    }

    @AfterEach
    void tearDown() {
        if (validatorFactory != null) validatorFactory.close();
    }

    private static void inject(Object target, String fieldName, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void reorderBindsLargeLongIdsAndReturnsWrappedSuccess() throws Exception {
        String response = mvc.perform(put("/ledger/reorder").contentType("application/json").content(VALID_BODY))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(0, json.path("code").asInt());
        assertTrue(json.path("data").isMissingNode() || json.path("data").isNull());

        ArgumentCaptor<LedgerReorderBO> captor = ArgumentCaptor.forClass(LedgerReorderBO.class);
        verify(ledgerService).reorderLedgers(captor.capture());
        LedgerReorderBO bo = captor.getValue();
        assertEquals(2092527587194163240L, bo.getExpected().get(0).getId());
        assertEquals(1, bo.getExpected().get(0).getSort());
        assertEquals(2092527587194163241L, bo.getOrder().get(0));
    }

    @Test
    void conflictReturnsStableBusinessCodeNot500() throws Exception {
        doThrow(ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_ORDER_CONFLICT))
                .when(ledgerService).reorderLedgers(any(LedgerReorderBO.class));

        String response = mvc.perform(put("/ledger/reorder").contentType("application/json").content(VALID_BODY))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode(), json.path("code").asInt());
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getMsg(), json.path("msg").asText());
    }

    @Test
    void missingRequiredListsAre400AndServiceNotCalled() throws Exception {
        String response = mvc.perform(put("/ledger/reorder").contentType("application/json")
                        .content("{\"expected\":null,\"order\":null}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(400, json.path("code").asInt());
        verify(ledgerService, never()).reorderLedgers(any(LedgerReorderBO.class));
    }

    @Test
    void invalidExpectedItemIs400AndServiceNotCalled() throws Exception {
        String response = mvc.perform(put("/ledger/reorder").contentType("application/json")
                        .content("{\"expected\":[{\"id\":null,\"sort\":1}],\"order\":[]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(400, json.path("code").asInt());
        verify(ledgerService, never()).reorderLedgers(any(LedgerReorderBO.class));
    }

}
