package com.bitledger.controller;

import com.bitledger.pojo.vo.RecordOverviewVO;
import com.bitledger.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 系统用户 Controller
 */
@Tag(name = "用户管理")
@RestController
@RequestMapping("/user")
public class UserController {

    @Resource
    private UserService userService;

    @GetMapping("/record-overview")
    @Operation(summary = "获得记账概览")
    public RecordOverviewVO recordOverview() {
        return userService.getRecordOverview();
    }

    @PutMapping("/theme")
    @Operation(summary = "更新当前用户主题")
    public void updateTheme(@RequestParam("theme") String theme) {
        userService.updateCurrentUserTheme(theme);
    }

}