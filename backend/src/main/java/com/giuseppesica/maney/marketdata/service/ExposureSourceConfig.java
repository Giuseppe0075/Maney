package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The issuer pages exposure weights are read from (docs/exposure-sources.md). None exists when
 * {@code maney.market-data.enabled=false}: linking and refreshing then answer 503.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "maney.market-data.enabled", matchIfMissing = true)
public class ExposureSourceConfig {

    @Bean
    public IsharesExposureSource isharesExposureSource() {
        return new IsharesExposureSource();
    }

    @Bean
    public VanguardExposureSource vanguardExposureSource() {
        return new VanguardExposureSource();
    }

    @Bean
    public InvescoExposureSource invescoExposureSource() {
        return new InvescoExposureSource();
    }

    @Bean
    public JustEtfExposureSource justEtfExposureSource() {
        return new JustEtfExposureSource();
    }

    @Bean
    public ExposurePageFetcher exposurePageFetcher(ManeyProperties properties) {
        return ExposurePageFetcher.create(properties.marketData().requestSpacing());
    }
}
