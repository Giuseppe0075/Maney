package com.giuseppesica.maney.support;

import com.giuseppesica.maney.marketdata.model.AssetClass;
import com.giuseppesica.maney.marketdata.model.Instrument;
import com.giuseppesica.maney.marketdata.model.InstrumentRepository;
import java.time.Instant;

/** Shared instruments saved as the server's resolution would leave them (only the server writes instruments). */
public final class TestInstruments {

    private TestInstruments() {}

    /** A resolved EUR equity fund named after its ISIN, priced through {@code symbol} (null: none). */
    public static Instrument save(InstrumentRepository instruments, String isin, String symbol) {
        Instrument instrument = new Instrument(isin, "Fund " + isin, "EUR", AssetClass.EQUITY);
        instrument.setSymbol(symbol);
        instrument.setListingResolvedAt(Instant.now());
        return instruments.save(instrument);
    }

    /** Saved as above and added to the user's list with the default tax settings; returns its id. */
    public static long add(InstrumentRepository instruments, Api.User user, String isin, String symbol)
            throws Exception {
        Instrument instrument = save(instruments, isin, symbol);
        user.addInstrument(isin);
        return instrument.getId();
    }
}
