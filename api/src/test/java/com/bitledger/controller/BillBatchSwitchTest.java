package com.bitledger.controller;

import com.bitledger.config.BillBatchProperties;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 批量账单独立开关：关闭时 JWT 接口明确拒绝，能力探测返回 false。
 */
class BillBatchSwitchTest {

    @Test
    void disabledRejectsJwtBusinessEndpoints() {
        BillBatchController controller = new BillBatchController();
        BillBatchProperties props = new BillBatchProperties();
        props.setEnabled(false);
        ReflectionTestUtils.setField(controller, "billBatchProperties", props);
        ReflectionTestUtils.setField(controller, "billRemarkRepairProperties",
                new com.bitledger.config.BillRemarkRepairProperties());
        ReflectionTestUtils.setField(controller, "mcpWriteProperties",
                new com.bitledger.config.McpWriteProperties());

        assertEquals(false, controller.capability().get("enabled"));
        MockMultipartFile file = new MockMultipartFile("file", "a.csv", "text/csv", "x".getBytes());
        ServiceException ex = assertThrows(ServiceException.class,
                () -> controller.upload(file, 1L, "alias", null));
        assertEquals(ErrorCodeConstants.BILL_BATCH_DISABLED.getCode(), ex.getCode());
        ServiceException ex2 = assertThrows(ServiceException.class,
                () -> controller.get(1L, 1, 20, null));
        assertEquals(ErrorCodeConstants.BILL_BATCH_DISABLED.getCode(), ex2.getCode());
        ServiceException ex3 = assertThrows(ServiceException.class,
                () -> controller.updateRow(new com.bitledger.pojo.bo.BillBatchRowUpdateBO()));
        assertEquals(ErrorCodeConstants.BILL_BATCH_DISABLED.getCode(), ex3.getCode());
        ServiceException ex4 = assertThrows(ServiceException.class,
                () -> controller.prepare(new com.bitledger.pojo.bo.BillBatchPrepareBO()));
        assertEquals(ErrorCodeConstants.BILL_BATCH_DISABLED.getCode(), ex4.getCode());
        ServiceException ex5 = assertThrows(ServiceException.class,
                () -> controller.confirm(new com.bitledger.pojo.bo.BillBatchConfirmBO()));
        assertEquals(ErrorCodeConstants.BILL_BATCH_DISABLED.getCode(), ex5.getCode());
    }

    @Test
    void enabledCapabilityTrue() {
        BillBatchController controller = new BillBatchController();
        BillBatchProperties props = new BillBatchProperties();
        props.setEnabled(true);
        ReflectionTestUtils.setField(controller, "billBatchProperties", props);
        ReflectionTestUtils.setField(controller, "billRemarkRepairProperties",
                new com.bitledger.config.BillRemarkRepairProperties());
        ReflectionTestUtils.setField(controller, "mcpWriteProperties",
                new com.bitledger.config.McpWriteProperties());
        assertEquals(true, controller.capability().get("enabled"));
        assertEquals(false, controller.capability().get("mcpWriteEnabled"));
    }
}
