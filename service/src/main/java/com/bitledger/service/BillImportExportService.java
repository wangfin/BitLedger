package com.bitledger.service;

import com.bitledger.pojo.bo.BillExportQueryBO;
import com.bitledger.pojo.vo.BillImportPreviewVO;
import com.bitledger.pojo.vo.BillImportResultVO;

/**
 * 账单 Excel 导入导出 Service
 */
public interface BillImportExportService {

    /**
     * 预览导入：解析上传 Excel，返回预览汇总（不进库），并自动补全分类/钱包到内存模型
     *
     * @param fileBytes Excel 文件字节流
     * @param filename  文件名（用于判断 xls/xlsx）
     * @param ledgerId  目标账本编号
     * @return 预览汇总
     */
    BillImportPreviewVO previewImport(byte[] fileBytes, String filename, Long ledgerId);

    /**
     * 正式导入：解析 Excel，事务内逐条插入账单并联动更新钱包余额；同唯一指纹的去重跳过
     *
     * @param fileBytes Excel 文件字节流
     * @param filename  文件名（用于判断 xls/xlsx）
     * @param ledgerId  目标账本编号
     * @return 导入结果
     */
    BillImportResultVO importBills(byte[] fileBytes, String filename, Long ledgerId);

    /**
     * 导出当前账本全部账单为 .xlsx 字节流
     *
     * @param ledgerId 账本编号
     * @param queryBO  查询入参（时间范围可选，可为空）
     * @return xlsx 字节流，用于 Controller 写下载响应
     */
    byte[] exportBills(Long ledgerId, BillExportQueryBO queryBO);

}