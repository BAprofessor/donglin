package com.donglin.tabletennis.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.auth.vo.UserProfileVO;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

/**
 * 登录认证与令牌管理服务。
 *
 * @author donglin
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final SysUserMapper sysUserMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${donglin.auth.token-ttl-hours:24}")
    private long tokenTtlHours;

    public LoginResponse login(String username, String password) {
        SysUser user = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
        if (user == null || !SysUser.STATUS_ACTIVE.equals(user.getStatus())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "账号不存在或已停用");
        }
        String inputHash = sha256Hex(password);
        if (!inputHash.equalsIgnoreCase(user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        String token = UUID.randomUUID().toString().replace("-", "");
        LoginUser loginUser = new LoginUser(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getEloScore(),
                user.getCreditScore());
        try {
            stringRedisTemplate.opsForValue().set(
                    RedisKeyConstants.authTokenKey(token),
                    objectMapper.writeValueAsString(loginUser),
                    Duration.ofHours(tokenTtlHours));
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "令牌生成失败");
        }
        return new LoginResponse(token, user.getId(), user.getUsername(), user.getNickname(),
                user.getEloScore(), user.getCreditScore(), user.getBalance());
    }

    public LoginUser resolveToken(String token) {
        String raw = stringRedisTemplate.opsForValue().get(RedisKeyConstants.authTokenKey(token));
        if (raw == null) {
            return null;
        }
        try {
            return objectMapper.readValue(raw, LoginUser.class);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    public UserProfileVO currentUserDetail(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return new UserProfileVO(
                user.getId(),
                user.getUsername(),
                user.getPhone(),
                user.getNickname(),
                user.getEloScore(),
                user.getCreditScore(),
                user.getBalance(),
                user.getStatus());
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            stringRedisTemplate.delete(RedisKeyConstants.authTokenKey(token));
        }
    }

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public record LoginResponse(
            String token,
            Long userId,
            String username,
            String nickname,
            Integer eloScore,
            Integer creditScore,
            java.math.BigDecimal balance
    ) {
    }
}
