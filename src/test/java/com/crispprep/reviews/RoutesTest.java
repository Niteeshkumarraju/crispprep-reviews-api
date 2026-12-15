package com.crispprep.reviews;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every API route is mapped where the website calls it (catches a class-level prefix doubling a path). */
@SpringBootTest
class RoutesTest {

    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapping;

    @Test
    void routesAreWhereTheWebsiteCallsThem() {
        Set<String> paths = mapping.getHandlerMethods().keySet().stream()
                .flatMap(info -> info.getPatternValues().stream()).collect(Collectors.toSet());
        for (String p : new String[] { "/api/admin/shop", "/api/admin/shop/test-email", "/api/admin/shop/orders/{receipt}",
                "/api/shop/orders", "/api/shop/verify", "/api/shop/webhook", "/api/me/paid/{key}/file",
                "/api/mocks", "/api/mocks/{id}/start", "/api/mocks/{id}/answers", "/api/mocks/{id}/submit", "/api/mocks/{id}/result", "/api/admin/mocks" }) {
            assertTrue(paths.contains(p), "missing route " + p);
        }
        paths.forEach(p -> assertTrue(p.indexOf("/api/") == p.lastIndexOf("/api/"), "doubled path " + p));
    }
}
