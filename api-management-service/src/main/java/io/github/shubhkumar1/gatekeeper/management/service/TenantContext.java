package io.github.shubhkumar1.gatekeeper.management.service;

import io.github.shubhkumar1.gatekeeper.management.entity.Organization;
import io.github.shubhkumar1.gatekeeper.management.entity.OrganizationStatus;
import io.github.shubhkumar1.gatekeeper.management.exception.ApiException;
import io.github.shubhkumar1.gatekeeper.management.repository.OrganizationRepository;
import io.github.shubhkumar1.gatekeeper.management.repository.ManagementUserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class TenantContext {

    private final OrganizationRepository organizationRepository;

    private final ManagementUserRepository users;

    public TenantContext(OrganizationRepository organizationRepository, ManagementUserRepository users) {
        this.users = users;
        this.organizationRepository = organizationRepository;
    }

    public Organization getOrganization() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if(!(authentication instanceof JwtAuthenticationToken)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Tenant identity is missing");
        }

        Object claim = ((JwtAuthenticationToken) authentication).getToken().getClaim("organizationId");
        Long organizationId = claim instanceof Number value ? value.longValue() : null;

        if(organizationId == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Tenant identity is missing");
        }

        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "Organization does not exist"));

        if(organization.getStatus() != OrganizationStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "The organization is not active");
        }

        if (!users.existsByOrganizationIdAndUsernameAndEnabledTrue(organizationId, authentication.getName())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Tenant account is no longer active");
        }
        return organization;
    }
}
