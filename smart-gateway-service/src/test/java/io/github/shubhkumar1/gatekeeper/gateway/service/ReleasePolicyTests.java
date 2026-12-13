package io.github.shubhkumar1.gatekeeper.gateway.service;

import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import static org.junit.jupiter.api.Assertions.*;

class ReleasePolicyTests {
    @Test void sharedCacheRequiresPublicOptInAndRejectsPrivateResponses() {
        var body = new byte[12];
        var response = ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON);
        assertFalse(ReleasePolicy.cacheable(response.body(body)));
        response.header("X-GateKeeper-Cache","public");
        assertTrue(ReleasePolicy.cacheable(response.body(body)));
        assertFalse(ReleasePolicy.cacheable(response.body(new byte[65537])));
        for (String header : new String[]{"Set-Cookie","Vary","Cache-Control","Content-Encoding"}) {
            assertFalse(ReleasePolicy.cacheable(ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                    .header("X-GateKeeper-Cache","public").header(header,"test").body(body)));
        }
    }
}
