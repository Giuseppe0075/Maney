package com.giuseppesica.maney.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * The login cookie of Spring Session (sessions in Postgres). Spelled out instead of relying on Boot copying
 * {@code server.servlet.session.cookie.*}, which it does only with an embedded server: this way the cookie is the
 * same in the app and in the tests that check it.
 */
@Configuration(proxyBeanMethods = false)
class SessionConfig {

    @Bean
    DefaultCookieSerializer cookieSerializer(
            @Value("${server.servlet.session.cookie.max-age}") Duration maxAge,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secure) {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName("SESSION");
        serializer.setUseHttpOnlyCookie(true);
        serializer.setSameSite("Lax");
        serializer.setUseSecureCookie(secure);
        serializer.setCookieMaxAge(Math.toIntExact(maxAge.toSeconds()));
        return serializer;
    }
}
