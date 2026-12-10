package com.bitledger.controller;

import com.bitledger.config.AuthInterceptor;
import com.bitledger.config.GlobalExceptionHandler;
import com.bitledger.config.GlobalResponseAdvice;
import com.bitledger.mapper.UserMapper;
import com.bitledger.service.JwtUtils;
import com.bitledger.service.LoginSessionService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.UserService;
import com.bitledger.service.impl.UserServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 昵称更新真实 MVC 绑定、校验、响应包装与认证拦截器契约测试（Mapper 为 mock，不连接数据库）。 */
class UserControllerTest {

    private MockMvc mvc;
    private UserMapper userMapper;
    private ObjectMapper objectMapper;
    private LocalValidatorFactoryBean validatorFactory;

    @BeforeEach
    void setUp() throws Exception {
        userMapper = mock(UserMapper.class);
        UserServiceImpl userService = new UserServiceImpl();
        inject(userService, "userMapper", userMapper);
        UserController controller = new UserController();
        inject(controller, "userService", userService);

        JwtUtils jwtUtils = mock(JwtUtils.class);
        UserService authUserService = mock(UserService.class);
        LoginSessionService loginSessionService = mock(LoginSessionService.class);
        when(jwtUtils.parseToken("valid-token")).thenReturn(new LoginUserContext.LoginUser(42L, "test"));
        when(authUserService.isUserEnabled(42L)).thenReturn(true);
        AuthInterceptor authInterceptor = new AuthInterceptor();
        inject(authInterceptor, "jwtUtils", jwtUtils);
        inject(authInterceptor, "userService", authUserService);
        inject(authInterceptor, "loginSessionService", loginSessionService);
        objectMapper = new ObjectMapper();
        inject(authInterceptor, "objectMapper", objectMapper);

        validatorFactory = new LocalValidatorFactoryBean();
        validatorFactory.afterPropertiesSet();
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalResponseAdvice(), new GlobalExceptionHandler())
                .setValidator(validatorFactory)
                .addInterceptors(authInterceptor)
                .build();
        when(userMapper.updateNickname(eq(42L), anyString())).thenReturn(1);
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
        if (validatorFactory != null) validatorFactory.close();
    }

    private static void inject(Object target, String fieldName, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    private JsonNode putNickname(String body, boolean authenticated) throws Exception {
        var request = put("/user/nickname").contentType("application/json").content(body);
        if (authenticated) request.header("Authorization", "Bearer valid-token");
        String response = mvc.perform(request).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response);
    }

    @Test
    void jsonBindingTrimResponseAdviceAnd32CharacterBoundary() throws Exception {
        JsonNode trimmed = putNickname("{\"nickname\":\"  中文昵称  \"}", true);
        assertEquals(0, trimmed.path("code").asInt());
        assertTrue(trimmed.path("data").isMissingNode() || trimmed.path("data").isNull());
        verify(userMapper).updateNickname(42L, "中文昵称");

        JsonNode boundary = putNickname("{\"nickname\":\"" + "界".repeat(32) + "\"}", true);
        assertEquals(0, boundary.path("code").asInt());
        verify(userMapper).updateNickname(42L, "界".repeat(32));
        verify(userMapper, never()).updateNickname(eq(99L), anyString());

        JsonNode targetField = putNickname("{\"nickname\":\"目标字段\",\"userId\":99}", true);
        assertTrue(targetField.path("code").asInt() == 0 || targetField.path("code").asInt() == 400);
        if (targetField.path("code").asInt() == 0) verify(userMapper).updateNickname(42L, "目标字段");
        verify(userMapper, never()).updateNickname(eq(99L), anyString());
    }

    @Test
    void invalidBodiesAre400AndDoNotUpdateMapper() throws Exception {
        for (String body : new String[]{"{}", "{\"nickname\":null}", "{\"nickname\":\"  \"}",
                "{\"nickname\":\"" + "界".repeat(33) + "\"}"}) {
            JsonNode result = putNickname(body, true);
            assertEquals(400, result.path("code").asInt(), body);
        }
        verify(userMapper, never()).updateNickname(eq(42L), anyString());
    }

    @Test
    void realAuthInterceptorRejectsAnonymousRequest() throws Exception {
        var response = mvc.perform(put("/user/nickname").contentType("application/json")
                        .content("{\"nickname\":\"新昵称\"}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        JsonNode result = objectMapper.readTree(response.getContentAsString());
        assertEquals(401, result.path("code").asInt());
        verify(userMapper, never()).updateNickname(eq(42L), anyString());
    }
}
