-- Bank statement adapters (docs/statement-adapters.md).

-- The account's IBAN, upper case without spaces; one per user. Used to recognise transfers between the user's accounts.
alter table account add column iban varchar(34);
create unique index uk_account_user_iban on account (user_id, iban) where iban is not null;

-- The merchant type of a card payment (e.g. "Grocery stores, supermarkets" from its MCC), when the statement says it.
alter table bank_import_row add column merchant_category varchar(100);

-- Built-in formats. AUTO is only a request value (detect the format), never stored.
alter table bank_mapping drop constraint ck_bank_mapping_preset;
alter table bank_mapping add constraint ck_bank_mapping_preset
    check (preset in ('REVOLUT', 'REVOLUT_REPORT', 'TRADE_REPUBLIC', 'GENERIC'));
