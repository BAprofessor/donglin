package com.donglin.tabletennis.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.auth.entity.SysUser;
import com.donglin.tabletennis.auth.mapper.SysUserMapper;
import com.donglin.tabletennis.auth.vo.UserProfileVO;
import com.donglin.tabletennis.cache.RedisKeyConstants;
import com.donglin.tabletennis.common.BusinessException;
import com.donglin.tabletennis.common.ErrorCode;
import com.donglin.tabletennis.common.SnowflakeIdGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 登录认证、注册、个人资料与令牌管理服务。
 *
 * @author donglin
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{3,32}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final int MIN_PASSWORD_LENGTH = 6;
    private static final int MAX_PASSWORD_LENGTH = 32;
    private static final int MAX_NICKNAME_LENGTH = 32;
    private static final int DEFAULT_ELO_SCORE = 1500;
    private static final int DEFAULT_CREDIT_SCORE = 100;
    private static final BigDecimal DEFAULT_INIT_BALANCE = new BigDecimal("1000.00");

    private final SysUserMapper sysUserMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final SnowflakeIdGenerator idGenerator;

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
        return issueTokenAndBuildResponse(user);
    }

    @Transactional(rollbackFor = Exception.class)
    public LoginResponse register(String rawUsername, String rawPhone, String password, String rawNickname) {
        String username = rawUsername == null ? "" : rawUsername.trim();
        String phone = rawPhone == null ? "" : rawPhone.trim();
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "用户名需为 3~32 位字母、数字或下划线");
        }
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "请输入有效的 11 位中国大陆手机号");
        }
        validatePasswordLength(password);

        String nickname = StringUtils.hasText(rawNickname) ? rawNickname.trim() : username;
        if (nickname.length() > MAX_NICKNAME_LENGTH) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "昵称长度不能超过 32 个字符");
        }

        if (sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username)) > 0) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST, "该用户名已被注册");
        }
        if (sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getPhone, phone)) > 0) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST, "该手机号已被注册");
        }

        SysUser user = new SysUser();
        user.setId(idGenerator.nextId());
        user.setUsername(username);
        user.setPhone(phone);
        user.setNickname(nickname);
        user.setPasswordHash(sha256Hex(password));
        user.setEloScore(DEFAULT_ELO_SCORE);
        user.setCreditScore(DEFAULT_CREDIT_SCORE);
        user.setBalance(DEFAULT_INIT_BALANCE);
        user.setStatus(SysUser.STATUS_ACTIVE);
        user.setRole(SysUser.ROLE_USER);

        try {
            sysUserMapper.insert(user);
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST, "用户名或手机号已被注册");
        }
        return issueTokenAndBuildResponse(user);
    }

    @Transactional(rollbackFor = Exception.class)
    public UserProfileVO updateProfile(Long userId, String rawNickname, String rawPhone) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        String nickname = rawNickname == null ? "" : rawNickname.trim();
        String phone = rawPhone == null ? "" : rawPhone.trim();
        if (!StringUtils.hasText(nickname) || nickname.length() > MAX_NICKNAME_LENGTH) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "昵称不能为空且不超过 32 个字符");
        }
        if (!PHONE_PATTERN.matcher(phone).matches()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "请输入有效的 11 位中国大陆手机号");
        }

        SysUser phoneOwner = sysUserMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getPhone, phone));
        if (phoneOwner != null && !Objects.equals(phoneOwner.getId(), userId)) {
            throw new BusinessException(ErrorCode.DUPLICATE_REQUEST, "该手机号已被其他账号使用");
        }

        user.setNickname(nickname);
        user.setPhone(phone);
        sysUserMapper.updateById(user);
        return toProfileVO(user);
    }

    @Transactional(rollbackFor = Exception.class)
    public void changePassword(Long userId, String oldPassword, String newPassword) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        if (!sha256Hex(oldPassword).equalsIgnoreCase(user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "原密码输入错误");
        }
        validatePasswordLength(newPassword);
        if (Objects.equals(oldPassword, newPassword)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "新密码不能与原密码相同");
        }
        user.setPasswordHash(sha256Hex(newPassword));
        sysUserMapper.updateById(user);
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
        return toProfileVO(user);
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            stringRedisTemplate.delete(RedisKeyConstants.authTokenKey(token));
        }
    }

    private LoginResponse issueTokenAndBuildResponse(SysUser user) {
        String role = StringUtils.hasText(user.getRole()) ? user.getRole() : SysUser.ROLE_USER;
        String token = UUID.randomUUID().toString().replace("-", "");
        LoginUser loginUser = new LoginUser(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getEloScore(),
                user.getCreditScore(),
                role);
        try {
            stringRedisTemplate.opsForValue().set(
                    RedisKeyConstants.authTokenKey(token),
                    objectMapper.writeValueAsString(loginUser),
                    Duration.ofHours(tokenTtlHours));
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "令牌生成失败");
        }
        return new LoginResponse(token, user.getId(), user.getUsername(), user.getNickname(),
                user.getEloScore(), user.getCreditScore(), user.getBalance(), role);
    }

    private UserProfileVO toProfileVO(SysUser user) {
        String role = StringUtils.hasText(user.getRole()) ? user.getRole() : SysUser.ROLE_USER;
        return new UserProfileVO(
                user.getId(),
                user.getUsername(),
                user.getPhone(),
                user.getNickname(),
                user.getEloScore(),
                user.getCreditScore(),
                user.getBalance(),
                user.getStatus(),
                role);
    }

    private void validatePasswordLength(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH || password.length() > MAX_PASSWORD_LENGTH) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "密码长度需为 6~32 个字符");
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
            BigDecimal balance,
            String role
    ) {
    }
}
