package com.donglin.tabletennis.auth;

import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.auth.vo.UserProfileVO;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                sysUserMapper, stringRedisTemplate, new ObjectMapper(), new SnowflakeIdGenerator(1, 1));
        ReflectionTestUtils.setField(authService, "tokenTtlHours", 24L);
    }

    @Test
    void registerCreatesUserAndIssuesToken() {
        when(sysUserMapper.selectCount(any())).thenReturn(0L, 0L);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);

        AuthService.LoginResponse res = authService.register("new_player", "13900001111", "secret123", "");

        assertNotNull(res.token());
        assertEquals("new_player", res.username());
        assertEquals("new_player", res.nickname());
        assertEquals(SysUser.ROLE_USER, res.role());
        verify(sysUserMapper).insert(any(SysUser.class));
    }

    @Test
    void registerRejectsInvalidPhone() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.register("new_player", "12345", "secret123", "测试"));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
    }

    @Test
    void changePasswordRejectsWrongOldPassword() {
        SysUser user = new SysUser();
        user.setId(1001L);
        user.setPasswordHash(AuthService.sha256Hex("123456"));
        when(sysUserMapper.selectById(1001L)).thenReturn(user);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> authService.changePassword(1001L, "wrongpass", "newpass123"));
        assertEquals(ErrorCode.PARAM_INVALID, ex.getErrorCode());
    }

    @Test
    void updateProfileUpdatesNicknameAndPhone() {
        SysUser user = new SysUser();
        user.setId(1001L);
        user.setUsername("alice");
        user.setPhone("13800001001");
        user.setNickname("旧昵称");
        user.setRole(SysUser.ROLE_USER);
        user.setStatus(SysUser.STATUS_ACTIVE);
        user.setBalance(new BigDecimal("1000.00"));
        when(sysUserMapper.selectById(1001L)).thenReturn(user);
        when(sysUserMapper.selectOne(any())).thenReturn(null);

        UserProfileVO vo = authService.updateProfile(1001L, "新昵称", "13911112222");

        assertEquals("新昵称", vo.nickname());
        assertEquals("13911112222", vo.phone());
        verify(sysUserMapper).updateById(user);
    }
}
