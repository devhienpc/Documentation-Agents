package com.example.docsportal.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChatAccessGuardTest {

    private final Map<String, ChatAccessGuard.CurrentUser> users = Map.of(
            "dev", new ChatAccessGuard.CurrentUser(1L, "dev", "DEV"),
            "admin", new ChatAccessGuard.CurrentUser(2L, "admin", "ADMIN"),
            "viewer", new ChatAccessGuard.CurrentUser(3L, "viewer", "VIEWER")
    );

    private final ChatAccessGuard guard = new ChatAccessGuard(null) {
        @Override
        Optional<CurrentUser> lookupUserInDb(String identity) {
            return Optional.ofNullable(users.get(identity));
        }
    };

    @Test
    void devAndAdminAllowedViaPrincipal() {
        MockHttpServletRequest devReq = new MockHttpServletRequest();
        devReq.setUserPrincipal(() -> "dev");
        devReq.addUserRole("DEV");
        ChatAccessGuard.CurrentUser dev = guard.authorize(devReq);
        assertEquals(1L, dev.id());
        assertEquals("DEV", dev.role());

        MockHttpServletRequest adminReq = new MockHttpServletRequest();
        adminReq.setUserPrincipal(() -> "admin");
        adminReq.addUserRole("ADMIN");
        assertEquals("ADMIN", guard.authorize(adminReq).role());
    }

    @Test
    void viewerGets403ViaPrincipalAndViaHeader() {
        MockHttpServletRequest principalViewer = new MockHttpServletRequest();
        principalViewer.setUserPrincipal(() -> "viewer");
        principalViewer.addUserRole("VIEWER");
        ResponseStatusException e1 = assertThrows(ResponseStatusException.class, () -> guard.authorize(principalViewer));
        assertEquals(403, e1.getStatusCode().value());

        MockHttpServletRequest headerViewer = new MockHttpServletRequest();
        headerViewer.addHeader(ChatAccessGuard.ROLE_HEADER, "VIEWER");
        ResponseStatusException e2 = assertThrows(ResponseStatusException.class, () -> guard.authorize(headerViewer));
        assertEquals(403, e2.getStatusCode().value());
    }

    @Test
    void devHeaderAndLocalFallbackWorkBeforeSecurityIsEnabled() {
        MockHttpServletRequest devHeader = new MockHttpServletRequest();
        devHeader.addHeader(ChatAccessGuard.ROLE_HEADER, "DEV");
        devHeader.addHeader(ChatAccessGuard.USER_ID_HEADER, "42");
        ChatAccessGuard.CurrentUser u = guard.authorize(devHeader);
        assertEquals(42L, u.id());
        assertEquals("DEV", u.role());

        MockHttpServletRequest plainLocal = new MockHttpServletRequest();
        assertNull(guard.authorize(plainLocal).id());
    }
}
