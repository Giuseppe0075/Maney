package com.giuseppesica.maney.api;

import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Served at {@code /api/csrf} (the {@code /api} prefix comes from {@code WebConfig}). */
@RestController
public class ApiController {

    /**
     * Makes sure the {@code XSRF-TOKEN} cookie is set, and also returns the token for clients that prefer
     * reading it from the body. Send it back in the {@code X-XSRF-TOKEN} header on POST/PUT/PATCH/DELETE.
     */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of(
                "headerName", token.getHeaderName(),
                "parameterName", token.getParameterName(),
                "token", token.getToken()
        );
    }
}
