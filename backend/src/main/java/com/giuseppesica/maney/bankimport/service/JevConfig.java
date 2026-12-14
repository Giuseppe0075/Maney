package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.config.ManeyProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** The Jev client, only when {@code maney.jev.api-key} is set (non-blank): otherwise Jev is not offered. */
@Configuration(proxyBeanMethods = false)
public class JevConfig {

    @Bean
    @Conditional(KeySet.class)
    public JevClient jevClient(ManeyProperties properties) {
        return HttpJevClient.create(properties.jev());
    }

    static class KeySet implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            String key = context.getEnvironment().getProperty("maney.jev.api-key", "");
            return !key.isBlank();
        }
    }
}
