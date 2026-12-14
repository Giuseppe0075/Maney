-- Invesco joins the issuers whose pages exposure weights are read from (docs/exposure-sources.md). Its product is the
-- site's country (uk) and its slug the page name; the weights come from the API the page itself calls.
alter table instrument drop constraint ck_instrument_exposure_source_issuer;
alter table instrument add constraint ck_instrument_exposure_source_issuer
    check (exposure_source_issuer in ('ISHARES', 'VANGUARD', 'INVESCO'));
