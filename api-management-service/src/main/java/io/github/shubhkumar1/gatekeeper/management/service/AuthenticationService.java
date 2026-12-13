package io.github.shubhkumar1.gatekeeper.management.service;

import io.github.shubhkumar1.gatekeeper.management.dto.requestDto.LoginRequest;
import io.github.shubhkumar1.gatekeeper.management.dto.responseDto.LoginResponse;
import io.github.shubhkumar1.gatekeeper.management.entity.ManagementUser;
import io.github.shubhkumar1.gatekeeper.management.entity.OrganizationStatus;
import io.github.shubhkumar1.gatekeeper.management.exception.ApiException;
import io.github.shubhkumar1.gatekeeper.management.repository.ManagementUserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class AuthenticationService {

    private final ManagementUserRepository managementUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final long expirationSeconds;
    private final String platformHash;
    private final String gatewayHash;

    public AuthenticationService(ManagementUserRepository managementUserRepository,
                                 PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder,
                                 @Value("${security.jwt.expiration-seconds}") long expirationSeconds,
                                 @Value("${security.platform-password}") String platformPassword,
                                 @Value("${security.gateway-password}") String gatewayPassword) {
        this.managementUserRepository = managementUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.expirationSeconds = expirationSeconds;
        if (platformPassword.length() < 16 || gatewayPassword.length() < 16 || platformPassword.equals(gatewayPassword)) {
            throw new IllegalArgumentException("Supply separate platform and gateway passwords of at least 16 characters");
        }
        this.platformHash = passwordEncoder.encode(platformPassword);
        this.gatewayHash = passwordEncoder.encode(gatewayPassword);
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest request) {

        ManagementUser user = managementUserRepository.findByUsername(request.getUsername())
                .orElseThrow(() -> {
                    passwordEncoder.matches(request.getPassword(), gatewayHash);
                    return invalidCredentials();
                });

        String hash = user.getPasswordHash();
        if (user.getOrganization() == null) {
            hash = switch (user.getRole().getName()) {
                case "PLATFORM_ADMIN" -> {
                    if (!"platform-admin".equals(user.getUsername())) throw invalidCredentials();
                    yield platformHash;
                }
                case "GATEWAY_SERVICE" -> {
                    if (!"gateway-service".equals(user.getUsername())) throw invalidCredentials();
                    yield gatewayHash;
                }
                default -> throw invalidCredentials();
            };
        }
        if(!user.isEnabled() || !passwordEncoder.matches(request.getPassword(), hash)) {
            throw invalidCredentials();
        }

        if(user.getOrganization() != null && user.getOrganization().getStatus() != OrganizationStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "The organization is not active");
        }

        Instant issuedAt = Instant.now();
        String role = user.getRole().getName();
        Long organizationId = user.getOrganization() == null ? null : user.getOrganization().getId();

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .id(java.util.UUID.randomUUID().toString())
                .issuer("gatekeeper-api-management")
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(expirationSeconds))
                .subject(user.getUsername())
                .claim("role", role);

        if(organizationId != null) {
            claims.claim("organizationId", organizationId);
        }

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims.build())).getTokenValue();

        return new LoginResponse(token, "Bearer", expirationSeconds, role, organizationId);
    }

    private RuntimeException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
    }
}
