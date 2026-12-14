-- Category suggestions from TypeSafe's Jev (docs/jev-suggestions.md).

-- What the user files under the category, in their own words; sent to Jev as the category's description.
alter table category add column hint varchar(500);

-- Jev's probability for the suggested category, its probability that any category fits (the companion Noul), its
-- next picks: [{"categoryId": 12, "probability": 0.18}, ...], at most 3, highest first, and whether it was unsure
-- (answered, but not both fit and probability >= 0.70): the transaction of an unsure row is never learned from.
alter table bank_import_row
    add column suggestion_probability  numeric(5, 4),
    add column suggestion_fit          numeric(5, 4),
    add column suggestion_alternatives jsonb   not null default '[]',
    add column suggestion_unsure       boolean not null default false,
    -- The user changed the row's category, kind, transfer account or status in the review: Jev never touches it again.
    add column user_decided            boolean not null default false;

alter table bank_import_row drop constraint ck_bank_import_row_suggestion_source;
alter table bank_import_row add constraint ck_bank_import_row_suggestion_source
    check (suggestion_source in ('RULE', 'HISTORY', 'JEV', 'NONE'));
