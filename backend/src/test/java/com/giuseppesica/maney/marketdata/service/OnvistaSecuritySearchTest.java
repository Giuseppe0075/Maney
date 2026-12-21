package com.giuseppesica.maney.marketdata.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.giuseppesica.maney.marketdata.service.SecuritySearch.Kind;
import com.giuseppesica.maney.marketdata.service.SecuritySearch.Security;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OnvistaSecuritySearchTest {

    private static final String ANSWER = """
            {"searchValue":"AAPL","list":[
              {"entityType":"STOCK","isin":"US0378331005","name":"Apple","symbol":"APC","homeSymbol":"AAPL"},
              {"entityType":"STOCK","isin":"CA03785Y1007","name":"Apple (CDR)","symbol":"APC8","homeSymbol":"AAPL"},
              {"entityType":"BOND","isin":"XS3414078850","name":"A bond on AAPL"},
              {"entityType":"INDEX","name":"An index without ISIN"},
              {"entityType":"FUND","isin":"IE00BK5BQT80","name":"Vanguard FTSE All-World","symbol":"VWCE"},
              {"entityType":"STOCK","isin":"US0378331006","name":"A wrong check digit","homeSymbol":"AAPL"},
              {"entityType":"STOCK","isin":"us5949181045","name":" Microsoft ","symbol":"MSF","homeSymbol":"MSFT"}
            ]}""";

    @Test
    void keepsSharesAndFundsWithAValidIsin() {
        assertThat(OnvistaSecuritySearch.parse(ANSWER))
                .containsExactly(
                        new Security("US0378331005", "Apple", Kind.STOCK, "AAPL", "APC"),
                        new Security("CA03785Y1007", "Apple (CDR)", Kind.STOCK, "AAPL", "APC8"),
                        new Security("IE00BK5BQT80", "Vanguard FTSE All-World", Kind.FUND, null, "VWCE"),
                        new Security("US5949181045", "Microsoft", Kind.STOCK, "MSFT", "MSF"));
    }

    @Test
    void anAnswerWithoutAListHasNoHits() {
        assertThat(OnvistaSecuritySearch.parse("{\"searchValue\":\"ZZZZ\"}")).isEmpty();
    }

    @Test
    void anUnreadableAnswerIsUnavailable() {
        assertThatThrownBy(() -> OnvistaSecuritySearch.parse("<html>busy</html>"))
                .isInstanceOf(MarketDataUnavailableException.class);
    }

    @Test
    void asksTheQueryEndpointAndTreatsAServerErrorAsUnavailable() {
        RestClient.Builder builder = OnvistaSecuritySearch.configure(RestClient.builder());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        OnvistaSecuritySearch search = new OnvistaSecuritySearch(builder.build());

        server.expect(requestTo("https://api.onvista.de/api/v1/instruments/query?searchValue=BRK.B&limit=20"))
                .andRespond(withSuccess(ANSWER, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.onvista.de/api/v1/instruments/query?searchValue=AAPL&limit=20"))
                .andRespond(withServerError());

        assertThat(search.search(" BRK.B ")).hasSize(4);
        assertThatThrownBy(() -> search.search("AAPL")).isInstanceOf(MarketDataUnavailableException.class);
        server.verify();
    }

    @Test
    void aTickerMatchesTheHomeTickerFirstThenTheGermanOne() {
        List<Security> hits = List.of(
                new Security("DE000A0F5UH1", "iShares STOXX Global Select Dividend", Kind.FUND, null, "ISPA"),
                new Security("XS0000000001", "Listed in Germany as ISP", Kind.STOCK, "OTHER", "isp"),
                new Security("IT0000072618", "Intesa Sanpaolo", Kind.STOCK, "ISP", "IES"),
                new Security("IT0000072618", "Intesa Sanpaolo again", Kind.STOCK, "ISP", "IES"),
                new Security("CH0334081137", "Something else", Kind.STOCK, "CRSP", "1CG"));

        assertThat(SecuritySearch.withTicker("ISP", hits))
                .extracting(Security::name)
                .containsExactly("Intesa Sanpaolo", "Listed in Germany as ISP");
        assertThat(SecuritySearch.withTicker("NOPE", hits)).isEmpty();
        assertThat(SecuritySearch.withIsin("CH0334081137", hits))
                .map(Security::name)
                .hasValue("Something else");
    }
}
