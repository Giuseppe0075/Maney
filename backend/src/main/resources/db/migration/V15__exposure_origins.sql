-- Where each dimension of an instrument's weights comes from (docs/exposure-sources.md, "Gaps"): the linked page
-- (PAGE), justETF filling what that page does not publish (JUSTETF), or typed by hand (TYPED). Null: no weights.
-- justETF can also be the linked page itself (issuer JUSTETF, product = the ISIN).
alter table instrument
    add column exposure_country_origin varchar(8),
    add column exposure_sector_origin  varchar(8),
    add constraint ck_instrument_exposure_country_origin
        check (exposure_country_origin in ('PAGE', 'JUSTETF', 'TYPED')),
    add constraint ck_instrument_exposure_sector_origin
        check (exposure_sector_origin in ('PAGE', 'JUSTETF', 'TYPED'));

alter table instrument drop constraint ck_instrument_exposure_source_issuer;
alter table instrument add constraint ck_instrument_exposure_source_issuer
    check (exposure_source_issuer in ('ISHARES', 'VANGUARD', 'INVESCO', 'JUSTETF'));

-- Existing weights: read from the page while linked, typed otherwise.
update instrument i
set exposure_country_origin = case when i.exposure_source_issuer is null then 'TYPED' else 'PAGE' end
where exists (select 1 from instrument_exposure e where e.instrument_id = i.id and e.dimension = 'COUNTRY');
update instrument i
set exposure_sector_origin = case when i.exposure_source_issuer is null then 'TYPED' else 'PAGE' end
where exists (select 1 from instrument_exposure e where e.instrument_id = i.id and e.dimension = 'SECTOR');
