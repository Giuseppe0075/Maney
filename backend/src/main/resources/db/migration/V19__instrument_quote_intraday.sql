-- Every quote stored by a refresh, for the 1D chart of the portfolio history (docs/phase-7-analysis.md). Only the
-- last 14 days are kept: the scheduled refresh deletes older rows.
create table instrument_quote_intraday (
    instrument_id bigint                      not null,
    -- Market time of the price, as instrument_quote.quoted_at.
    quoted_at     timestamp(6) with time zone not null,
    price         numeric(19, 6)              not null,
    currency      varchar(3)                  not null,
    constraint pk_instrument_quote_intraday primary key (instrument_id, quoted_at),
    constraint fk_instrument_quote_intraday_instrument foreign key (instrument_id) references instrument (id) on delete cascade
);

-- The retention delete scans by time.
create index ix_instrument_quote_intraday_quoted_at on instrument_quote_intraday (quoted_at);
