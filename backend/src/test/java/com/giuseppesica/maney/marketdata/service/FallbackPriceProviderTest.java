package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The composite's merge logic, with two in-memory providers standing in for Google Finance and Deutsche Börse. */
class FallbackPriceProviderTest {

    private static final Instant AT = Instant.parse("2026-12-11T16:35:00Z");

    /** Answers the keys it has quotes for and records every call. */
    static class FakeProvider implements PriceProvider {
        final String name;
        final PriceKey key;
        final Map<String, Quote> quotes = new HashMap<>();
        final List<List<String>> calls = new ArrayList<>();
        RuntimeException failure;
        boolean catchingUp;

        FakeProvider(String name, PriceKey key) {
            this.name = name;
            this.key = key;
        }

        FakeProvider answering(String key, String price) {
            quotes.put(key, new Quote(key, new BigDecimal(price), "EUR", null, AT, name));
            return this;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public PriceKey key() {
            return key;
        }

        @Override
        public Map<String, Quote> latest(Collection<PriceTarget> targets) {
            calls.add(targets.stream().map(PriceTarget::key).toList());
            if (failure != null) {
                throw failure;
            }
            Map<String, Quote> answer = new HashMap<>();
            targets.forEach(t -> {
                if (quotes.containsKey(t.key())) {
                    answer.put(t.key(), quotes.get(t.key()));
                }
            });
            return answer;
        }

        @Override
        public boolean catchingUp() {
            return catchingUp;
        }

        @Override
        public List<DailyClose> history(String key, LocalDate from) {
            return List.of(new DailyClose(from, BigDecimal.ONE, "EUR"));
        }

        @Override
        public List<InstrumentCandidate> search(String query) {
            return List.of(new InstrumentCandidate(null, null, name, null, "EUR"));
        }
    }

    private final FakeProvider google = new FakeProvider("google", PriceKey.ISIN);
    private final FakeProvider boerse = new FakeProvider("boerse", PriceKey.ISIN);
    private final FallbackPriceProvider provider = new FallbackPriceProvider("google-finance", google, boerse);

    private static List<PriceTarget> targets(String... isins) {
        return Arrays.stream(isins)
                .map(i -> new PriceTarget(i, "EUR", i + ".AS"))
                .toList();
    }

    @Test
    void theFallbackIsAskedOnceForWhatThePrimaryDidNotAnswer() {
        google.answering("A", "1").answering("B", "2");
        boerse.answering("B", "20").answering("C", "30");

        Map<String, Quote> quotes = provider.latest(targets("A", "B", "C", "D"));

        assertThat(google.calls).containsExactly(List.of("A", "B", "C", "D"));
        assertThat(boerse.calls).containsExactly(List.of("C", "D"));
        assertThat(quotes).containsOnlyKeys("A", "B", "C");
        assertThat(quotes.get("B").source()).isEqualTo("google"); // the primary wins
        assertThat(quotes.get("C").source()).isEqualTo("boerse");
        assertThat(provider.name()).isEqualTo("google-finance");
    }

    @Test
    void aFailingPrimaryLeavesEverythingToTheFallback() {
        google.failure = new IllegalStateException("boom");
        boerse.answering("A", "10").answering("B", "20");

        assertThat(provider.latest(targets("A", "B"))).containsOnlyKeys("A", "B");
        assertThat(boerse.calls).containsExactly(List.of("A", "B"));
    }

    @Test
    void aFailingFallbackKeepsThePrimarysQuotes() {
        google.answering("A", "1");
        boerse.failure = new MarketDataUnavailableException("down");

        assertThat(provider.latest(targets("A", "B"))).containsOnlyKeys("A");
    }

    @Test
    void whenThePrimaryAnswersEverythingTheFallbackIsNotAskedNorCatchingUp() {
        google.answering("A", "1");
        boerse.catchingUp = true;

        assertThat(provider.latest(targets("A", "A"))).containsOnlyKeys("A");

        assertThat(google.calls).containsExactly(List.of("A")); // duplicates asked once
        assertThat(boerse.calls).isEmpty();
        assertThat(provider.catchingUp()).isFalse();

        provider.latest(targets("A", "B"));
        assertThat(provider.catchingUp()).isTrue(); // the fallback was asked and has work left
    }

    @Test
    void quotesForKeysNotAskedForAreIgnored() {
        PriceProvider sloppy = new FakeProvider("sloppy", PriceKey.ISIN) {
            @Override
            public Map<String, Quote> latest(Collection<PriceTarget> targets) {
                calls.add(targets.stream().map(PriceTarget::key).toList());
                return Map.of("X", new Quote("X", BigDecimal.TEN, "EUR", null, AT));
            }
        };
        FallbackPriceProvider composite = new FallbackPriceProvider("composite", sloppy, boerse);

        assertThat(composite.latest(targets("A"))).isEmpty();
        assertThat(boerse.calls).containsExactly(List.of("A"));
    }

    @Test
    void nothingIsAskedForNoTargets() {
        assertThat(provider.latest(List.of())).isEmpty();
        assertThat(google.calls).isEmpty();
        assertThat(boerse.calls).isEmpty();
    }

    @Test
    void historyAndSearchComeFromTheFallback() {
        assertThat(provider.providesHistory()).isTrue();
        assertThat(provider.history("A", LocalDate.of(2026, 1, 2)))
                .containsExactly(new DailyClose(LocalDate.of(2026, 1, 2), BigDecimal.ONE, "EUR"));
        assertThat(provider.search("A"))
                .extracting(InstrumentCandidate::exchange)
                .containsExactly("boerse");
        assertThat(provider.key()).isEqualTo(PriceKey.ISIN);
    }

    @Test
    void bothProvidersMustUseTheSameKey() {
        assertThatThrownBy(() -> new FallbackPriceProvider("x", google, new FakeProvider("yahoo", PriceKey.SYMBOL)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void googleFinanceIsAProviderNameKeyedByIsin() {
        assertThat(MarketDataConfig.keyOf(MarketDataConfig.GOOGLE_FINANCE)).isEqualTo(PriceKey.ISIN);
        assertThatThrownBy(() -> MarketDataConfig.keyOf("bloomberg"))
                .hasMessageContaining("google-finance, deutsche-boerse or yahoo");
    }
}
