-- Daily closes loaded from justETF's price history (source HISTORY): added only on days with no other close, replaced
-- by the live provider and by imports.
alter table instrument_price_daily drop constraint ck_instrument_price_daily_source;
alter table instrument_price_daily add constraint ck_instrument_price_daily_source
    check (source in ('PROVIDER', 'MANUAL', 'SHEET', 'HISTORY'));

-- Instruments already in the app do not load their history by themselves: the owner starts each one by hand
-- (POST /api/instruments/{id}/history). Instruments created from now on load it after creation.
update instrument set history_loaded_at = now() where history_loaded_at is null;
