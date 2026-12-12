package com.bitledger.controller;

import com.bitledger.config.GlobalExceptionHandler;
import com.bitledger.config.GlobalResponseAdvice;
import com.bitledger.pojo.vo.StatsTopExpenseVO;
import com.bitledger.service.StatsService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 大额支出端点 MockMvc 契约测试（Service 为 mock，不连库）。
 */
class StatsTopExpensesControllerTest {

    private MockMvc mvc;
    private StatsService statsService;
    private ObjectMapper objectMapper;
    private LocalValidatorFactoryBean validatorFactory;

    @BeforeEach
    void setUp() throws Exception {
        statsService = mock(StatsService.class);
        StatsController controller = new StatsController();
        var field = StatsController.class.getDeclaredField("statsService");
        field.setAccessible(true);
        field.set(controller, statsService);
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
        if (validatorFactory != null) {
            validatorFactory.close();
        }
    }

    @Test
    void topExpensesBindsStringIdsRangeAndWrapsRows() throws Exception {
        StatsTopExpenseVO row = new StatsTopExpenseVO();
        row.setBillId(2092527587194163240L);
        row.setBillTime(LocalDateTime.of(2026, 12, 8, 12, 10, 0));
        row.setAmount(new BigDecimal("88.50"));
        row.setCategoryName("餐饮");
        row.setWalletName("招商银行");
        when(statsService.getTopExpenses(eq(2092527587194163240L), any(), any(), eq(10)))
                .thenReturn(List.of(row));

        String response = mvc.perform(get("/stats/top-expenses")
                        .param("ledgerId", "2092527587194163240")
                        .param("billTimeStart", "2026-12-01 00:00:00")
                        .param("billTimeEnd", "2027-01-01 00:00:00")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode body = objectMapper.readTree(response);
        assertEquals(0, body.path("code").asInt());
        JsonNode data = body.path("data");
        assertEquals(1, data.size());
        assertEquals(2092527587194163240L, data.get(0).path("billId").asLong());
        assertEquals("88.5", data.get(0).path("amount").asText());
        assertEquals("餐饮", data.get(0).path("categoryName").asText());
        assertEquals("招商银行", data.get(0).path("walletName").asText());
        assertTrue(data.get(0).has("billTime"));
        ArgumentCaptor<LocalDateTime> start = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> end = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(statsService).getTopExpenses(eq(2092527587194163240L), start.capture(), end.capture(), eq(10));
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0), start.getValue());
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 0), end.getValue());
    }

    @Test
    void topExpensesWithoutLimitPassesNullForServiceDefault() throws Exception {
        when(statsService.getTopExpenses(any(), any(), any(), any())).thenReturn(List.of());
        String response = mvc.perform(get("/stats/top-expenses")
                        .param("ledgerId", "1")
                        .param("billTimeStart", "2026-12-01 00:00:00")
                        .param("billTimeEnd", "2027-01-01 00:00:00"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode body = objectMapper.readTree(response);
        assertEquals(0, body.path("code").asInt());
        assertEquals(0, body.path("data").size());
        verify(statsService).getTopExpenses(eq(1L), any(), any(), isNull());
    }

    @Test
    void topExpensesMissingRangeIsRejectedWithoutCallingService() throws Exception {
        String response = mvc.perform(get("/stats/top-expenses")
                        .param("ledgerId", "1")
                        .param("billTimeEnd", "2027-01-01 00:00:00"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode body = objectMapper.readTree(response);
        assertEquals(400, body.path("code").asInt());
        verifyNoInteractions(statsService);
    }
}
