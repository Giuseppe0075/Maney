-- The issuer page an instrument's country and sector weights are read from (docs/exposure-sources.md). Only the parts
-- are stored, never the pasted URL: each issuer rebuilds its URL from a constant host plus these validated parts.
alter table instrument
    -- ISHARES or VANGUARD; null = not linked, the weights are typed by hand
    add column exposure_source_issuer  varchar(16),
    -- The issuer's product path parts, e.g. uk/individual/251882 (iShares) or professional/equity/9679 (Vanguard)
    add column exposure_source_product varchar(64),
    add column exposure_source_slug    varchar(200),
    -- The issuer's date of the weights: the older of the two dimensions' dates
    add column exposure_as_of          date,
    -- The last fetch attempt, successful or not
    add column exposure_fetched_at     timestamp(6) with time zone,
    -- Why the last fetch failed; null after a success
    add column exposure_fetch_error    varchar(255),
    add constraint ck_instrument_exposure_source_issuer
        check (exposure_source_issuer in ('ISHARES', 'VANGUARD')),
    add constraint ck_instrument_exposure_source_parts
        check ((exposure_source_issuer is null and exposure_source_product is null and exposure_source_slug is null)
            or (exposure_source_issuer is not null and exposure_source_product is not null
                and exposure_source_slug is not null));
