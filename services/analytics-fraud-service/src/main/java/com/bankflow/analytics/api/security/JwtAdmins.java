package com.bankflow.analytics.api.security;

import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Identifie l'administrateur qui agit à partir du JWT : {@code sub}, claims {@code role} et {@code
 * demo} (ADR-005, ADR-007 section 5).
 */
public final class JwtAdmins {

    private static final String ADMIN_ROLE = "ROLE_ADMIN";

    private JwtAdmins() {}

    public static boolean isAdmin(Jwt jwt) {
        return ADMIN_ROLE.equals(jwt.getClaimAsString("role"));
    }

    /**
     * Administrateur restreint aux clients de démonstration : le jeton porte {@code demo = true}.
     */
    public static boolean isDemoOnly(Jwt jwt) {
        return Boolean.TRUE.equals(jwt.getClaimAsBoolean("demo"));
    }

    public static UUID adminId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
