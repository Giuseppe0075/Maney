-- When the price history of the instrument's current symbol was last loaded; null = not loaded yet (or the symbol
-- changed since). The backfill job retries every instrument with a symbol and no value here.
alter table instrument add column history_loaded_at timestamp(6) with time zone;
