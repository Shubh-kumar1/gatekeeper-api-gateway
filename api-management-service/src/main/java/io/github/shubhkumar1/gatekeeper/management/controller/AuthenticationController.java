package io.github.shubhkumar1.gatekeeper.management.controller;

import io.github.shubhkumar1.gatekeeper.management.dto.requestDto.LoginRequest;
import io.github.shubhkumar1.gatekeeper.management.dto.responseDto.LoginResponse;
import io.github.shubhkumar1.gatekeeper.management.service.AuthenticationService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthenticationController {

    private final AuthenticationService authenticationService;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final org.springframework.data.redis.core.StringRedisTemplate redis;
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> ATTEMPTS =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "local n=redis.call('INCR',KEYS[1]); if n==1 then redis.call('EXPIRE',KEYS[1],60) end; return n",
                    Long.class);

    public AuthenticationController(AuthenticationService authenticationService,
            org.springframework.jdbc.core.JdbcTemplate db, org.springframework.data.redis.core.StringRedisTemplate redis) {
        this.db = db;
        this.redis = redis;
        this.authenticationService = authenticationService;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request,
            jakarta.servlet.http.HttpServletRequest http) {
        String peer = http.getRemoteAddr();
        String account = java.util.UUID.nameUUIDFromBytes(request.getUsername().toLowerCase(java.util.Locale.ROOT)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        try {
            if (over("login:peer:" + peer, 60) || over("login:account:" + account, 10)) {
                return ResponseEntity.status(429).header("Retry-After", "60").build();
            }
        } catch (org.springframework.dao.DataAccessException unavailable) {
            return ResponseEntity.status(503).build();
        }
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(authenticationService.login(request));
    }

    private boolean over(String key, int max) {
        Long count = redis.execute(ATTEMPTS, java.util.List.of(key));
        return count == null || count > max;
    }

    @PostMapping("/logout")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<Void> logout(@org.springframework.security.core.annotation.AuthenticationPrincipal
                                       org.springframework.security.oauth2.jwt.Jwt jwt) {
        db.update("delete from revoked_sessions where expires_at <= ?", java.time.Instant.now().getEpochSecond());
        db.update("insert into revoked_sessions(token_id,expires_at) values (?,?)",
                jwt.getId(), jwt.getExpiresAt().getEpochSecond());
        return ResponseEntity.noContent().build();
    }

}
