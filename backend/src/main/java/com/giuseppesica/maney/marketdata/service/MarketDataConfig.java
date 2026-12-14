package com.giuseppesica.maney.marketdata.service;

import com.giuseppesica.maney.config.ManeyProperties;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The providers that call out. None exists when {@code maney.market-data.enabled=false}. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "maney.market-data.enabled", matchIfMissing = true)
public class MarketDataConfig {

    /** Google Finance's quote pages, with Deutsche Börse for whatever Google does not answer (the default). */
    public static final String GOOGLE_FINANCE = "google-finance";

    public static final String DEUTSCHE_BOERSE = "deutsche-boerse";
    public static final String YAHOO = "yahoo";

    /**
     * What the configured provider identifies instruments by; known even when market data is disabled, because it
     * decides whether a symbol change invalidates stored prices.
     */
    public static PriceKey keyOf(String providerName) {
        return switch (providerName) {
            case GOOGLE_FINANCE, DEUTSCHE_BOERSE -> PriceKey.ISIN;
            case YAHOO -> PriceKey.SYMBOL;
            default ->
                throw new IllegalStateException("Unknown maney.market-data.price-provider: " + providerName + " (use "
                        + GOOGLE_FINANCE + ", " + DEUTSCHE_BOERSE + " or " + YAHOO + ")");
        };
    }

    @Bean
    public PriceProvider priceProvider(ManeyProperties properties, Clock clock) {
        ManeyProperties.MarketData settings = properties.marketData();
        String name = settings.priceProvider();
        keyOf(name); // fails fast on an unknown name
        if (name.equals(YAHOO)) {
            return YahooPriceProvider.create(clock);
        }
        PriceProvider deutscheBoerse =
                DeutscheBoersePriceProvider.create(settings.maxDownloadsPerRefresh(), settings.requestSpacing());
        if (name.equals(DEUTSCHE_BOERSE)) {
            return deutscheBoerse;
        }
        return new FallbackPriceProvider(
                GOOGLE_FINANCE, GoogleFinancePriceProvider.create(settings.requestSpacing(), clock), deutscheBoerse);
    }

    @Bean
    public FxRateProvider fxRateProvider(Clock clock) {
        return EcbFxRateProvider.create(clock);
    }
}
