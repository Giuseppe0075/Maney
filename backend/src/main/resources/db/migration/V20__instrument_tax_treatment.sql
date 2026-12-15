-- How Italian tax treats an instrument's gains and losses (docs/phase-3-investments.md, "Estimated tax"):
-- FUND = funds/ETFs (UCITS): gains are redditi di capitale, taxed one by one, never offset by losses;
-- OTHER = ETCs, shares, certificates: gains and losses are redditi diversi and offset each other.
-- Losses on funds are redditi diversi too, so they can offset OTHER gains.
alter table instrument add column tax_treatment varchar(10);

update instrument set tax_treatment = case when asset_class = 'COMMODITY' then 'OTHER' else 'FUND' end;

alter table instrument
    alter column tax_treatment set not null,
    add constraint ck_instrument_tax_treatment check (tax_treatment in ('FUND', 'OTHER'));
