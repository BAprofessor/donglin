package com.donglin.tabletennis.auth;

import com.donglin.tabletennis.auth.vo.UserProfileVO;
import com.donglin.tabletennis.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户认证、注册与个人资料接口。
 *
 * @author donglin
 */
@Tag(name = "认证与个人账户")
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String AUTH_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final AuthService authService;

    @Operation(summary = "球友或管理员登录获取 Bearer Token")
    @PostMapping("/login")
    public ApiResponse<AuthService.LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        return ApiResponse.ok(authService.login(req.getUsername(), req.getPassword()));
    }

    @Operation(summary = "注册新球友账号并自动登录")
    @RateLimit(scope = "register", windowSeconds = 60, maxRequests = 10, dimension = RateLimit.LimitDimension.IP)
    @PostMapping("/register")
    public ApiResponse<AuthService.LoginResponse> register(@Valid @RequestBody RegisterRequest req) {
        return ApiResponse.ok(authService.register(
                req.getUsername(), req.getPhone(), req.getPassword(), req.getNickname()));
    }

    @Operation(summary = "获取当前登录球友个人档案")
    @GetMapping("/me")
    public ApiResponse<UserProfileVO> me() {
        LoginUser current = UserContext.requireUser();
        return ApiResponse.ok(authService.currentUserDetail(current.getUserId()));
    }

    @Operation(summary = "修改个人资料（昵称与手机号）")
    @PutMapping("/profile")
    public ApiResponse<UserProfileVO> updateProfile(@Valid @RequestBody UpdateProfileRequest req) {
        LoginUser current = UserContext.requireUser();
        return ApiResponse.ok(authService.updateProfile(current.getUserId(), req.getNickname(), req.getPhone()));
    }

    @Operation(summary = "修改登录密码")
    @PostMapping("/password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        LoginUser current = UserContext.requireUser();
        authService.changePassword(current.getUserId(), req.getOldPassword(), req.getNewPassword());
        return ApiResponse.ok();
    }

    @Operation(summary = "退出登录")
    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request) {
        String token = extractBearerToken(request);
        authService.logout(token);
        return ApiResponse.ok();
    }

    public static String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader(AUTH_HEADER);
        if (StringUtils.hasText(header) && header.startsWith(BEARER_PREFIX)) {
            return header.substring(BEARER_PREFIX.length()).trim();
        }
        return null;
    }

    @Data
    public static class LoginRequest {
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "密码不能为空")
        private String password;
    }

    @Data
    public static class RegisterRequest {
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "手机号不能为空")
        private String phone;
        @NotBlank(message = "密码不能为空")
        private String password;
        private String nickname;
    }

    @Data
    public static class UpdateProfileRequest {
        @NotBlank(message = "昵称不能为空")
        private String nickname;
        @NotBlank(message = "手机号不能为空")
        private String phone;
    }

    @Data
    public static class ChangePasswordRequest {
        @NotBlank(message = "原密码不能为空")
        private String oldPassword;
        @NotBlank(message = "新密码不能为空")
        private String newPassword;
    }
}
