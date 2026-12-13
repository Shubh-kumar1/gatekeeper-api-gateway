package io.github.shubhkumar1.gatekeeper.management.repository;

import io.github.shubhkumar1.gatekeeper.management.entity.ManagementUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ManagementUserRepository extends JpaRepository<ManagementUser, Long> {

    Optional<ManagementUser> findByUsername(String username);

    Optional<ManagementUser> findByOrganizationId(Long organizationId);

    boolean existsByOrganizationIdAndUsernameAndEnabledTrue(Long organizationId, String username);

    boolean existsByUsername(String username);

}
