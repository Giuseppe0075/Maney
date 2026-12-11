-- Country and sector weights of an instrument, typed from its factsheet (docs/phase-7-analysis.md). Global like the
-- instrument. Weights are percentages; a dimension's weights add up to at most 100 (checked by the service), the rest
-- is "other" in the reports.
create table instrument_exposure (
    instrument_id bigint        not null,
    -- COUNTRY or SECTOR
    dimension     varchar(16)   not null,
    -- ISO 3166-1 alpha-2 country code, or a Sector name
    key           varchar(32)   not null,
    weight        numeric(7, 4) not null,
    constraint pk_instrument_exposure primary key (instrument_id, dimension, key),
    constraint fk_instrument_exposure_instrument foreign key (instrument_id) references instrument (id) on delete cascade,
    constraint ck_instrument_exposure_dimension check (dimension in ('COUNTRY', 'SECTOR')),
    constraint ck_instrument_exposure_weight check (weight > 0 and weight <= 100)
);

-- When the exposure was last saved; null = never typed.
alter table instrument add column exposure_updated_at timestamp(6) with time zone;
