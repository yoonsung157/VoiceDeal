package com.voicedeal.admin;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import com.voicedeal.common.ApiException;
import com.voicedeal.common.AuthenticatedUser;

/** 세션의 오래된 권한을 신뢰하지 않고 매 관리자 요청마다 DB의 활성 역할을 확인한다. */
@Component
@Profile("!skeleton")
public class AdminAccess {
    private final JdbcClient jdbc;
    public AdminAccess(JdbcClient jdbc) { this.jdbc = jdbc; }
    public boolean allowed(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
            && authentication.getPrincipal() instanceof AuthenticatedUser user && isAdmin(user.id());
    }
    public boolean isAdmin(long id) {
        return jdbc.sql("SELECT EXISTS(SELECT 1 FROM users WHERE id=:id AND role='ADMIN' AND status='ACTIVE')")
            .param("id", id).query(Boolean.class).single();
    }
    public void require(long id) {
        if (!isAdmin(id)) throw new ApiException(HttpStatus.FORBIDDEN, "ADMIN_REQUIRED", "관리자 권한이 필요합니다.");
    }
}
