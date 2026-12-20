package com.quizme;

import com.quizme.dto.CredentialsLoginRequestDto;
import com.quizme.dto.CurrentUserDto;
import com.quizme.dto.RegisterCredentialsRequestDto;
import com.quizme.dto.VerifyEmailRequestDto;
import com.quizme.exceptionhandler.ApiError;
import com.quizme.mappers.ResultToResponseEntityMapper;
import com.quizme.auth.CookieUtil;
import com.quizme.repos.UserRepo;
import com.quizme.services.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final ResultToResponseEntityMapper responseMapper;
    private final AuthService authService;
    private final UserService userService;
    private final UserRepo userRepo;
    private final CookieUtil cookieUtil;

    public AuthController(ResultToResponseEntityMapper responseMapper,
                          AuthService authService,
                          UserService userService,
                          UserRepo userRepo,
                          CookieUtil cookieUtil) {
        this.responseMapper = responseMapper;
        this.authService = authService;
        this.userService = userService;
        this.userRepo = userRepo;
        this.cookieUtil = cookieUtil;
    }

    @GetMapping("/me")
    public ResponseEntity<CurrentUserDto> currentUser(@AuthenticationPrincipal UserDetails authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        return userRepo.findByEmail(authUser.getUsername())
                .map(user -> ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .body(new CurrentUserDto(user.getUsername())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody RegisterCredentialsRequestDto body, HttpServletRequest request) {
        var result = authService.register(body);
        return responseMapper.map(result, request.getRequestURI());
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody CredentialsLoginRequestDto body, HttpServletRequest request) {
        var result = authService.login(body);
        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }

        ResponseCookie refreshCookie = cookieUtil.createRefreshTokenCookie(result.success().refreshToken());
        ResponseCookie accessCookie = cookieUtil.createAccessTokenCookie(result.success().accessToken());
        return ResponseEntity
                .ok()
                .header(HttpHeaders.SET_COOKIE, accessCookie.toString())
                .header(HttpHeaders.SET_COOKIE, refreshCookie.toString())
                .build();
    }

    @GetMapping("/refresh")
    public ResponseEntity<?> refresh(HttpServletRequest request) {
        ApiError noTokenError = new ApiError(HttpStatus.BAD_REQUEST.value(),
                HttpStatus.BAD_REQUEST.name(),
                "Missing refresh token cookie",
                request.getRequestURI());

        var refreshTokenOpt = cookieUtil.getCookieValue(request, CookieUtil.REFRESH_TOKEN_COOKIE_NAME);
        if (refreshTokenOpt.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(noTokenError);
        }
        var result = userService.refreshToken(refreshTokenOpt.get());
        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }
        var refreshCookie = cookieUtil.createRefreshTokenCookie(result.success().refreshToken());
        var accessCookie = cookieUtil.createAccessTokenCookie(result.success().accessToken());
        return ResponseEntity
                .ok()
                .header(HttpHeaders.SET_COOKIE, accessCookie.toString())
                .header(HttpHeaders.SET_COOKIE, refreshCookie.toString())
                .build();
    }

    @PostMapping("/verify-email")
    public ResponseEntity<?> verifyEmail(@RequestBody VerifyEmailRequestDto dto, HttpServletRequest request) {
        var result = authService.verifyEmail(dto);

        if (result.failure() != null) {
            return responseMapper.map(result, request.getRequestURI());
        }

        return ResponseEntity.ok().build();
    }
}
