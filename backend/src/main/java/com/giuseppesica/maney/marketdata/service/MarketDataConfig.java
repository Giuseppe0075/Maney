package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The providers that call out, and the scheduling of {@link MarketDataJobs}. None of this exists when
 * {@code maney.market-data.enabled=false}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "maney.market-data.enabled", matchIfMissing = true)
@EnableScheduling
@EnableAsync
public class MarketDataConfig {

    @Bean
    public PriceProvider priceProvider(ManeyProperties properties, Clock clock) {
        String name = properties.marketData().priceProvider();
        return switch (name) {
            case "yahoo" -> YahooPriceProvider.create(clock);
            default ->
                throw new IllegalStateException("Unknown maney.market-data.price-provider: " + name + " (use yahoo)");
        };
    }

    @Bean
    public FxRateProvider fxRateProvider(Clock clock) {
        return EcbFxRateProvider.create(clock);
    }
}
