package com.bitledger.controller;

import com.bitledger.config.GlobalExceptionHandler;
import com.bitledger.config.GlobalResponseAdvice;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.StatsCalendarScopeBO;
import com.bitledger.pojo.vo.BillCalendarDayScopeVO;
import com.bitledger.pojo.vo.BillScopeDailyItemVO;
import com.bitledger.pojo.vo.CalendarMonthScopeVO;
import com.bitledger.pojo.vo.CalendarMonthVO;
import com.bitledger.pojo.vo.ScopeLedgerVO;
import com.bitledger.service.BillService;
import com.bitledger.service.StatsService;
import com.bitledger.utils.ServiceExceptionUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 多账本日历范围接口 MockMvc 契约测试（Service 为 mock，不连库/不启动完整容器）。
 * <p>锁定 wire：POST JSON、字符串大 ID、月份/日期必填、分页上限、成功包装与统一范围错误码。
 */
class CalendarScopeControllerTest {

    private static final String LARGE_ID_1 = "2092527587194163240";
    private static final String LARGE_ID_2 = "2092527587194163241";

    private MockMvc mvc;
    private StatsService statsService;
    private BillService billService;
    private ObjectMapper objectMapper;
    private LocalValidatorFactoryBean validatorFactory;

    @BeforeEach
    void setUp() throws Exception {
        statsService = mock(StatsService.class);
        billService = mock(BillService.class);
        StatsController statsController = new StatsController();
        BillController billController = new BillController();
        inject(statsController, "statsService", statsService);
        inject(billController, "billService", billService);
        // TagService 仅旧详情/分页路径使用，本批范围接口不触碰
        inject(billController, "tagService", mock(com.bitledger.service.TagService.class));
        // 与线上实际 Jackson 行为对齐：LocalDateTime 走 JavaTime 默认 ISO 文本（既有全部账单接口一致）
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        validatorFactory = new LocalValidatorFactoryBean();
        validatorFactory.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(statsController, billController)
                .setControllerAdvice(new GlobalResponseAdvice(), new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(objectMapper))
                .setValidator(validatorFactory)
                .build();
    }

    @AfterEach
    void tearDown() {
        if (validatorFactory != null) {
            validatorFactory.close();
        }
    }

    private static void inject(Object target, String fieldName, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void calendarMonthScopeBindsStringIdsAndReturnsActualLedgerSet() throws Exception {
        CalendarMonthScopeVO responseVO = new CalendarMonthScopeVO();
        responseVO.setMonth("2026-12");
        responseVO.setScope("SELECTED");
        responseVO.setLedgerIds(Arrays.asList(LARGE_ID_1, LARGE_ID_2));
        responseVO.setLedgers(Arrays.asList(ref(LARGE_ID_1, "日常"), ref(LARGE_ID_2, "旅行")));
        responseVO.setAmountsAvailable(true);
        responseVO.setTotalExpense(new BigDecimal("100.00"));
        responseVO.setTotalIncome(new BigDecimal("20.00"));
        responseVO.setBalance(new BigDecimal("-80.00"));
        CalendarMonthVO.DayItem day = new CalendarMonthVO.DayItem();
        day.setDate("2026-12-01");
        day.setExpenseAmount(new BigDecimal("10.00"));
        day.setIncomeAmount(BigDecimal.ZERO);
        responseVO.setDays(Collections.singletonList(day));
        when(statsService.getCalendarMonthScope(any(StatsCalendarScopeBO.class))).thenReturn(responseVO);

        String body = "{\"scope\":\"SELECTED\",\"ledgerIds\":[\"" + LARGE_ID_1 + "\",\"" + LARGE_ID_2
                + "\"],\"month\":\"2026-12\"}";
        String response = mvc.perform(post("/stats/calendar-month/scope")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(0, json.path("code").asInt());
        assertEquals("2026-12", json.path("data").path("month").asText());
        assertEquals("SELECTED", json.path("data").path("scope").asText());
        // 大 ID 必须保持 wire 字符串，不能被 JS 精度截断
        assertEquals(LARGE_ID_1, json.path("data").path("ledgerIds").get(0).asText());
        assertEquals(LARGE_ID_2, json.path("data").path("ledgerIds").get(1).asText());
        assertEquals(LARGE_ID_1, json.path("data").path("ledgers").get(0).path("id").asText());
        assertEquals("日常", json.path("data").path("ledgers").get(0).path("name").asText());

        ArgumentCaptor<StatsCalendarScopeBO> captor = ArgumentCaptor.forClass(StatsCalendarScopeBO.class);
        verify(statsService).getCalendarMonthScope(captor.capture());
        assertEquals(Arrays.asList(LARGE_ID_1, LARGE_ID_2), captor.getValue().getLedgerIds());
        assertEquals("2026-12", captor.getValue().getMonth());
    }

    @Test
    void calendarMonthScopeMissingMonthIs400AndServiceNotCalled() throws Exception {
        String response = mvc.perform(post("/stats/calendar-month/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"month\":\"\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(400, json.path("code").asInt());
        verify(statsService, never()).getCalendarMonthScope(any(StatsCalendarScopeBO.class));
    }

    @Test
    void calendarMonthScopeInvalidSelectionReturnsStableBusinessCode() throws Exception {
        when(statsService.getCalendarMonthScope(any(StatsCalendarScopeBO.class)))
                .thenThrow(ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_SCOPE_INVALID));

        String response = mvc.perform(post("/stats/calendar-month/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"SELECTED\",\"ledgerIds\":[\"" + LARGE_ID_1 + "\"],\"month\":\"2026-12\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(ErrorCodeConstants.LEDGER_SCOPE_INVALID.getCode(), json.path("code").asInt());
    }

    @Test
    void calendarDayScopeBindsDatePagingAndStringIds() throws Exception {
        BillCalendarDayScopeVO responseVO = new BillCalendarDayScopeVO();
        responseVO.setDate("2026-12-05");
        responseVO.setScope("SELECTED");
        responseVO.setLedgerIds(Arrays.asList(LARGE_ID_1, LARGE_ID_2));
        responseVO.setLedgers(Arrays.asList(ref(LARGE_ID_1, "日常"), ref(LARGE_ID_2, "旅行")));
        responseVO.setAmountsAvailable(false);
        responseVO.setTotal(37L);
        responseVO.setPageNo(2);
        responseVO.setPageSize(2);
        BillScopeDailyItemVO item = new BillScopeDailyItemVO();
        item.setId("9000000000000000001");
        item.setLedgerId(LARGE_ID_1);
        item.setLedgerName("日常");
        item.setType(1);
        item.setAmount(new BigDecimal("12.34"));
        item.setBillTime(LocalDateTime.of(2026, 12, 5, 12, 0, 0));
        responseVO.setList(Collections.singletonList(item));
        when(billService.getCalendarDayScope(any(BillCalendarDayScopeBO.class))).thenReturn(responseVO);

        String body = "{\"scope\":\"SELECTED\",\"ledgerIds\":[\"" + LARGE_ID_1 + "\",\"" + LARGE_ID_2
                + "\"],\"date\":\"2026-12-05\",\"pageNo\":2,\"pageSize\":2}";
        String response = mvc.perform(post("/bill/calendar-day/scope")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(0, json.path("code").asInt());
        assertEquals("2026-12-05", json.path("data").path("date").asText());
        assertEquals(37, json.path("data").path("total").asInt());
        assertEquals(LARGE_ID_1, json.path("data").path("list").get(0).path("ledgerId").asText());
        assertEquals("9000000000000000001", json.path("data").path("list").get(0).path("id").asText());
        assertEquals("2026-12-05T12:00:00", json.path("data").path("list").get(0).path("billTime").asText());

        ArgumentCaptor<BillCalendarDayScopeBO> captor = ArgumentCaptor.forClass(BillCalendarDayScopeBO.class);
        verify(billService).getCalendarDayScope(captor.capture());
        assertEquals("2026-12-05", captor.getValue().getDate());
        assertEquals(2, captor.getValue().getPageNo());
        assertEquals(2, captor.getValue().getPageSize());
        assertEquals(Arrays.asList(LARGE_ID_1, LARGE_ID_2), captor.getValue().getLedgerIds());
    }

    @Test
    void calendarDayScopePageSizeOver100Is400AndServiceNotCalled() throws Exception {
        String response = mvc.perform(post("/bill/calendar-day/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"date\":\"2026-12-05\",\"pageNo\":1,\"pageSize\":101}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(400, json.path("code").asInt());
        verify(billService, never()).getCalendarDayScope(any(BillCalendarDayScopeBO.class));
    }

    @Test
    void calendarDayScopeZeroPageSizeIs400AndServiceNotCalled() throws Exception {
        // 仅新日端点：0 不是“不分页”；只接受显式 -1 或 1~100
        String response = mvc.perform(post("/bill/calendar-day/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"date\":\"2026-12-05\",\"pageNo\":1,\"pageSize\":0}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(400, json.path("code").asInt());
        verify(billService, never()).getCalendarDayScope(any(BillCalendarDayScopeBO.class));
    }

    @Test
    void calendarDayScopeLargePageNoBindsAtContractLayer() throws Exception {
        // 大页码在契约层按 Integer 绑定，偏移乘法在 service 用 long（服务/IT 覆盖）
        when(billService.getCalendarDayScope(any(BillCalendarDayScopeBO.class)))
                .thenReturn(new BillCalendarDayScopeVO());
        String response = mvc.perform(post("/bill/calendar-day/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"date\":\"2026-12-05\",\"pageNo\":2147483647,\"pageSize\":100}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(0, json.path("code").asInt());
        ArgumentCaptor<BillCalendarDayScopeBO> captor = ArgumentCaptor.forClass(BillCalendarDayScopeBO.class);
        verify(billService).getCalendarDayScope(captor.capture());
        assertEquals(2147483647, captor.getValue().getPageNo());
        assertEquals(100, captor.getValue().getPageSize());
    }

    @Test
    void calendarDayScopeNegativeOnePageSizeStillMeansNoPaging() throws Exception {
        when(billService.getCalendarDayScope(any(BillCalendarDayScopeBO.class)))
                .thenReturn(new BillCalendarDayScopeVO());
        String response = mvc.perform(post("/bill/calendar-day/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"date\":\"2026-12-05\",\"pageNo\":1,\"pageSize\":-1}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(0, json.path("code").asInt());
        verify(billService).getCalendarDayScope(any(BillCalendarDayScopeBO.class));
    }

    @Test
    void calendarDayScopeMissingDateIs400AndServiceNotCalled() throws Exception {
        String response = mvc.perform(post("/bill/calendar-day/scope")
                        .contentType("application/json")
                        .content("{\"scope\":\"ALL\",\"date\":\"\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(response);
        assertEquals(400, json.path("code").asInt());
        verify(billService, never()).getCalendarDayScope(any(BillCalendarDayScopeBO.class));
    }

    private static ScopeLedgerVO ref(String id, String name) {
        ScopeLedgerVO ref = new ScopeLedgerVO();
        ref.setId(id);
        ref.setName(name);
        return ref;
    }
}
