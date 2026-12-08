package io.github.shubhkumar1.gatekeeper.management;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
class ApiManagementServiceApplicationTests {
    @Autowired JdbcTemplate db;

    @Test
    void migrationsCreateTheTwoPlatformAccountsAndAnEmptyRouteRegistry() {
        assertEquals(2, db.queryForObject("select count(*) from management_users where organization_id is null", Integer.class));
        assertEquals(0, db.queryForObject("select count(*) from api_routes", Integer.class));
    }
}
