package com.bitledger.service;

import com.bitledger.pojo.vo.BackupImportPreviewVO;
import com.bitledger.pojo.vo.BackupImportResultVO;

/**
 * 数据备份/恢复 Service
 * <p>备份文件为 JSON（version=1），仅支持导入到新账本（v1 不做原账本覆盖恢复），
 * 故导入接口入参为目标账本 ledgerId。
 */
public interface BackupService {

    /**
     * 导出指定账本的全部数据为备份 JSON 字节流（仅 deleted=0，
     * 分类仅导出账本私有 ledgerId=源账本，预置分类 ledgerId=0 不导出）
     *
     * @param ledgerId 账本编号
     * @return 备份 JSON 字节流（UTF-8）
     */
    byte[] exportBackup(Long ledgerId);

    /**
     * 预览导入：解析上传的备份 JSON，返回各表条数汇总（不落库）
     *
     * @param fileBytes     备份文件字节流
     * @param filename      文件名（用于判断 .json）
     * @param targetLedgerId 目标账本编号
     * @return 各表条数汇总
     */
    BackupImportPreviewVO previewImport(byte[] fileBytes, String filename, Long targetLedgerId);

    /**
     * 正式导入：事务内将备份数据导入目标账本，各表按自然键/唯一键去重
     *
     * @param fileBytes      备份文件字节流
     * @param filename       文件名（用于判断 .json）
     * @param targetLedgerId 目标账本编号
     * @return 各表成功/跳过数
     */
    BackupImportResultVO importBackup(byte[] fileBytes, String filename, Long targetLedgerId);

}