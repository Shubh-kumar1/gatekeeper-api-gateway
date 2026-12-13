package io.github.shubhkumar1.gatekeeper.management;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import java.util.List;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Transactional
class TenantTrafficTests {
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate db;
    @MockitoBean StringRedisTemplate redis;
    private MockMvc mvc;

    @BeforeEach void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test void signedOutAndServiceAccountsCannotReadTraffic() throws Exception {
        mvc.perform(get("/api/tenant/traffic")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/tenant/traffic").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_GATEWAY_SERVICE"))))
                .andExpect(status().isForbidden());
        verifyNoInteractions(redis);
    }

    @Test void loginBudgetStopsRequestsBeforeAuthentication() throws Exception {
        when(redis.execute(org.mockito.ArgumentMatchers.<org.springframework.data.redis.core.script.RedisScript<Long>>any(),
                anyList(), eq("60"))).thenReturn(1L, 11L);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login")
                .contentType("application/json").content("{\"username\":\"budget-test\",\"password\":\"unused\"}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "60"));
    }

    @Test @SuppressWarnings("unchecked")
    void tenantClaimDeterminesHistoryEvenIfAnotherOrganizationIsRequested() throws Exception {
        db.update("insert into organizations(id,name,slug,status,created_at,updated_at) values(7,'Seven','seven','ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
        db.update("insert into management_users(organization_id,role_id,username,password_hash,enabled,created_at,updated_at) select 7,id,'user','unused',true,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP from roles where name='TENANT_ADMIN'");
        ListOperations<String,String> lists = mock(ListOperations.class);
        when(redis.opsForList()).thenReturn(lists);
        when(lists.range("gateway:traffic:7",0,999)).thenReturn(List.of("{\"id\":\"test-record\"}"));
        mvc.perform(get("/api/tenant/traffic").param("organizationId","8").with(jwt()
                .jwt(j -> j.claim("organizationId",7)).authorities(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value("test-record"));
        verify(lists).range("gateway:traffic:7",0,999);
        verifyNoMoreInteractions(lists);
    }
}
