# Jev category suggestions for bank imports (design and contract)

Goal: after a bank statement is uploaded, every expense and income row comes with a category suggested by
TypeSafe's **Jev**, called through **OpenRouter**'s decisions endpoint (`POST https://openrouter.ai/api/alpha/decisions`,
same `{model, state, questions}` body and `answers` shape as TypeSafe's own API), guided by how the user categorizes:
a short hint per category and examples of past transactions filed under it. The user then walks through the rows in a
quick-review panel: accept, pick another category, add a note. Nothing is automatic; this only speeds up the review.

Rules (saved `category_rule`s) stay first: a row a rule matched is not sent to Jev. Jev replaces the "history"
guess and fills the rows nothing matched.

Guidance followed: TypeSafe's skill (`typesafe-ai/skills`) and docs. One judgment per question, the full option list
(no shortlist), option descriptions in `criteria`, a companion Noul for "nothing fits", decisions in code with
thresholds, no dates or arithmetic sent to the model, and every call failure reported as an error, not as an answer.

## Settings

- `maney.jev.api-key=${MANEY_JEV_API_KEY:}`: an **OpenRouter** API key. Jev is used only when it is set (non-blank).
  Secret: env only. Sent as `Authorization: Bearer <key>`, with `X-Title: Maney` (OpenRouter's attribution header).
- `maney.jev.url=${MANEY_JEV_URL:https://openrouter.ai/api/alpha/decisions}` (the full endpoint, POSTed as is),
  `maney.jev.model=${MANEY_JEV_MODEL:~typesafe/jev-latest}`, `maney.jev.timeout=20s` (per request),
  `maney.jev.concurrency=6`, `maney.jev.deadline=90s` (no request starts later than that after the call began).
- Bound in `ManeyProperties.Jev` (with defaults when absent; a blank url or model, as docker compose passes an unset
  variable, means the default). `docker-compose.yml` passes `MANEY_JEV_API_KEY`, `MANEY_JEV_URL` and `MANEY_JEV_MODEL`
  (default empty); `.env.example` documents them. Tests leave the key empty, so nothing calls out.

## Data model (`V16__jev_suggestions.sql`)

- `category.hint varchar(500)` null: what the user files under the category, in their own words ("supermarket and
  grocery shops, not restaurants"). Sent to Jev as the category's description.
- `bank_import_row`:
  - `suggestion_probability numeric(5,4)` null: Jev's probability for the suggested category (0..1).
  - `suggestion_fit numeric(5,4)` null: Jev's probability that any category fits (the companion Noul).
  - `suggestion_alternatives jsonb not null default '[]'`: Jev's next picks, `[{"categoryId": 12, "probability":
    0.18}, ...]`, at most 3, probability ≥ 0.05, highest first, excluding the suggested category.
  - `suggestion_unsure boolean not null default false`: Jev answered the row and was not sure (see "Unsure rows").
  - `user_decided boolean not null default false`: the user changed the row in the review (see "The user's choice").
  - The `suggestion_source` check gains `JEV`.

## The request (one per row, all wording in one class `JevQuestions`)

```json
{
  "model": "~typesafe/jev-latest",
  "state": {
    "transaction": {
      "description": "PAYPAL *NETFLIX.COM",
      "counterparty": "Netflix",
      "amount": "12.99 EUR",
      "direction": "money out"
    }
  },
  "questions": {
    "category": {
      "type": "choice",
      "instructions": "Which of my categories does `transaction` belong to?",
      "criteria": {
        "Abbonamenti": {"what": "streaming and app subscriptions", "examples": ["Spotify", "Netflix"]},
        "Spesa": {"examples": ["Esselunga", "Coop"]},
        "Regali": null
      }
    },
    "fits": {
      "type": "noul",
      "instructions": {
        "question": "Does `transaction` belong to one of my categories?",
        "my_categories": {
          "Abbonamenti": {"what": "streaming and app subscriptions", "examples": ["Spotify", "Netflix"]},
          "Spesa": {"examples": ["Esselunga", "Coop"]},
          "Regali": null
        }
      },
      "criteria": {
        "true": "One of my categories is for this kind of spending or income",
        "false": "None of my categories is for this kind of spending or income"
      }
    }
  }
}
```

- The fit Noul carries the category list (`my_categories`, the same map as the Choice's `criteria`) because questions
  are answered independently: without it the Noul cannot see the categories and answered about 0.7 for everything,
  including a pharmacy with no matching category. With it: 0.96-0.98 when a category fits, 0.14-0.29 when none does
  (measured on 6 test transactions through OpenRouter).
- `direction` is "money out" (EXPENSE) or "money in" (INCOME). No date, balance, account or user data is sent.
  `merchant_type` (e.g. "Grocery stores, supermarkets") is added when the statement gives the merchant's type (the
  card payment's MCC, docs/statement-adapters.md).
  `counterparty` is left out when the file has none; `description` is cut at 300 characters.
- **Options** (`criteria` keys) are the category's display name: the name, or `Parent / Name` for a subcategory.
  Two equal labels get ` (2)`, ` (3)` appended; code maps labels back to ids. Options for a row of kind K: every
  category of the user except those used only by transactions of the other kind (EXPENSE vs INCOME). Unused categories
  are offered to both. Order: most used for kind K first (then by name). At most 255 (the API's limit): the least used
  are dropped.
- **Option value**: an object with `what` (the hint, when set) and `examples` (when any), or `null` when neither.
  Examples for category C and kind K, newest first, distinct case-insensitively, at most 5, each cut at 80 characters:
  the merchant text (`Merchant.text(description, counterparty)`) of committed bank rows whose transaction has category C,
  then notes of ledger transactions of kind K with category C.
- Wording, option building and thresholds live in `bankimport/service/JevQuestions.java` (and nowhere else). The
  exact request is logged at DEBUG.

## Reading the answers (code decides; starting thresholds, constants in `JevQuestions`)

Constants `FIT_YES = 0.70` and `MIN_TOP_PROBABILITY = 0.35`.

| `fits` (Noul) | top Choice probability | Row gets |
|---|---|---|
| ≥ 0.70 | ≥ 0.35 | Category = top choice, source `JEV`, probability, fit, alternatives (next picks, the chosen one excluded) stored |
| otherwise | | No Jev category: category null, source `NONE`, probability null, `suggestion_fit` stored, alternatives = up to 3 top picks (probability ≥ 0.05) **including** the top choice, as guesses |

The frontend shows the probability as a percentage and marks a suggestion "sure" when fit ≥ 0.70 and probability ≥ 0.70.

## Unsure rows

- **Definition**: a row is unsure when Jev answered it and not (fit ≥ `FIT_YES` 0.70 and top probability ≥ `SURE` 0.70,
  both in `JevQuestions`). That covers rows with guesses only and rows pre-filled with a weak pick (fit ≥ 0.70, top
  between 0.35 and 0.70). Rows Jev did not answer (rule, history, no key, a failed request) are not unsure. Every Jev
  write sets `suggestion_unsure` (true or false); the review never changes it. Exposed as `suggestionUnsure` on the row.
- **UI**: unsure rows are highlighted in the review table and the quick review, so the user looks at them.
- **Never learned from**: the transaction an unsure row becomes is left out of every context built from past data,
  whatever category the user picks: Jev's examples from committed bank rows (`BankImportRowRepository.findCategorizedRows`),
  Jev's examples from ledger notes and the HISTORY suggester's note matching (both through
  `LedgerLookupRepository.findCategorizedNotes`, which skips transactions linked to an unsure row of the user).
- **Why**: the user often sends money to people (a friend paid back for groceries or a dinner). The statement cannot show
  what it was for, so Jev should stay unsure there; if the user's answer for one such row became an example or a history
  match, later transfers to the same person would be suggested confidently from a guess the statement cannot support.
- **Teaching Jev those cases**: corrections on unsure rows are deliberately not learned from (the user's decision, kept
  even though a code review suggested learning from them). The way to teach Jev is the category's **hint** ("money
  sent to friends for shared dinners", "not transfers to people"), which is sent with every request.

## The user's choice

- The review `PATCH` sets `user_decided` on a row when it changes the row's category, kind, transfer account or status
  (a row sent with the same values, e.g. by an autosave of untouched rows, is not marked). Rules learned with
  "remember" and applied to other rows do not mark them. Exposed as `userDecided` on the row.
- `/suggest` never asks about a `user_decided` row, and the write guard checks it again, so a re-run (or another tab's
  automatic run) never replaces a category the user picked, even on a row still `PENDING`.

## API

- `POST /api/bank-imports/{id}/suggest` (no body) → 200 `SuggestResponse { bankImport: BankImportResponse, asked:
  int, suggested: int, failed: int, notAsked: int, problem: string|null }`.
  - 404 when the import is not the user's. 409 `IMPORT_NOT_OPEN` (property `importStatus`) when it is committed or
    discarded. 409 `ASSISTANT_NOT_CONFIGURED` when no key is set. 409 `SUGGESTION_RUNNING` while another call for the
    same import is under way (an in-memory set of import ids, released when the call ends; enough for one instance).
  - Rows asked: status `PENDING`, not `user_decided`, kind `EXPENSE` or `INCOME`, source not `RULE` (`JEV` rows are
    asked again). At most 300 per call (the rest are left as they are and counted in neither `asked` nor `failed`; the
    frontend can call again).
  - **Deadline**: no request starts after `maney.jev.deadline` (90 s). Rows not started by then are left unchanged and
    counted in `notAsked` (neither `asked` nor `failed`), with `problem` "Jev ran out of time: ask again for the
    remaining N rows". Requests already running finish (each has its own 20 s timeout).
  - Context (categories, hints, examples, rows) is read in one read-only transaction; Jev is called **outside** any
    transaction, up to `concurrency` requests at a time (virtual threads + semaphore); results are written in one
    transaction.
  - **Write guard**: a row is updated only if it is still `PENDING` and not `user_decided`, with the same kind, source
    and category as when it was read. A row the user changed meanwhile keeps the user's choice.
  - Failures (OpenRouter's statuses; from its error body `{"error":{"code","message"}}` only the status and code are
    logged at WARN; the message, which may echo the request, only at DEBUG, cut to 200 characters; none of it is shown
    to the user):
    - 429, 500, 502, 503 and 529 are retried once after `Retry-After` (capped at 5 s) or 1 s; still failing, they are
      "Jev is busy: try again in a minute".
    - These stop the whole call (no further request is sent; the rows not asked yet count in `failed`), with `problem`:
      401 "OpenRouter refused the API key"; 402 "OpenRouter: not enough credits"; 403 "OpenRouter refused the request
      (spend limit or key disabled)"; 404 "OpenRouter cannot serve the model <model>"; 413 "The request to Jev is too
      large".
    - 524 and read timeouts are "Jev did not answer in time"; any other 5xx is "Jev is busy: try again in a minute";
      any other status "Jev returned an error (HTTP n)"; an unreadable body "Jev returned an answer Maney could not
      read".
    - Each answer's `type` is checked before its numbers: a missing answer, a `refusal` or another type, or a choice not
      among the options, counts as failed for that row.
    - Failed rows keep their earlier suggestion. `problem`: the stop's cause when the call was stopped; else the
      deadline message when rows were not asked; else, when every request failed, the cause (the last one when they
      differ).
- `BankImportResponse` gains `assistantAvailable: boolean` (key set).
- `BankImportRowResponse` gains `suggestionProbability: number|null`, `suggestionFit: number|null`,
  `suggestionAlternatives: [{categoryId, probability}]` (never null), `suggestionUnsure: boolean`, `userDecided:
  boolean`. `suggestionSource` may be `JEV`.
- Categories: `CategoryRequest` gains optional `hint` (`@Size(max = 500)`, blank → null), `CategoryResponse` gains
  `hint`. Same replace semantics as the other fields of the update.
- Review `PATCH` is unchanged except that it sets `user_decided` (see "The user's choice"). The upload is unchanged (still synchronous, rules + history only); the frontend calls
  `/suggest` right after it.

## Backend structure

- `bankimport/service/JevClient` (interface): `JevAnswer ask(JevRequest)` throwing `JevException` (with a kind:
  `UNAUTHORIZED`, `REFUSED` (402/403/404/413; like `UNAUTHORIZED` it stops the call), `RATE_LIMITED`, `TIMEOUT`,
  `ERROR`). `HttpJevClient` implements it with Spring's `RestClient`, `Authorization: Bearer`, `X-Title: Maney`,
  `User-Agent: Maney (personal finance app)`, connect timeout 5 s, read timeout from settings. Only built when a key is
  set (`JevConfig`); otherwise the service sees no client.
- `bankimport/service/JevSuggester` (or inside `BankImportService` as a separate public method `suggest`, with the
  transaction boundaries above). Business logic in services; controller only authenticates and maps.

## Tests

- `HttpJevClientTest` (MockRestServiceServer): the request JSON shape and headers; parsing a choice + noul answer and a
  refusal; 401 → `UNAUTHORIZED`; 402/403/404/413 → `REFUSED`; 429 then 200 is retried once; 529 then 503 → busy;
  500 then 200 retried; 400 → `ERROR`; 524 and read timeouts → `TIMEOUT`.
- `JevQuestionsTest` (pure): labels and duplicates, option filtering by kind and order, examples (distinct, cut, at
  most 5), the truth table above, alternatives.
- `JevSuggestionsIntegrationTest` also: commits one sure and one unsure row (the next upload's history and Jev examples
  contain only the sure row's text); a pending row whose category the user changed is not asked and keeps it; past
  the deadline (3 s in that test) rows are counted in `notAsked`; a second call during the first → 409
  `SUGGESTION_RUNNING`; another user's category, hint, committed bank row and note never appear in the requests.
- `JevSuggestionsIntegrationTest` (Postgres, a fake `JevClient` bean answering from the description): upload a Revolut
  file, `/suggest` fills the right rows (rule rows untouched, transfers and duplicates untouched), probabilities and
  alternatives in the response; a row reviewed between read and write keeps the user's choice (fake client that
  reviews a row via the repository during `ask`); another user's import → 404; committed import → 409; no client →
  409 `ASSISTANT_NOT_CONFIGURED`; category hint saved, returned and sent; a failing client → `failed` and `problem`,
  rows unchanged.

## Implementation notes (backend)

- `JevSuggestionService.suggest`: the three steps run in `TransactionTemplate`s (read-only, none, read-write); the
  write locks the import (`SELECT ... FOR UPDATE`, as review and commit do) and answers 409 `IMPORT_NOT_OPEN` if it was
  committed or discarded while Jev answered. The response is then read like `GET /{id}`.
- Order of checks: another user's import → 404 (even without a key), then no key → 409 `ASSISTANT_NOT_CONFIGURED`, then
  not in review → 409 `IMPORT_NOT_OPEN` (property `importStatus`), then a call already running → 409
  `SUGGESTION_RUNNING`.
- `asked` counts the rows started (sent, or skipped after a stop); rows of a kind the user has no category to offer for are not
  asked. A suggested category deleted while Jev answered is not written; alternatives naming a deleted category are
  dropped when written and when the import is read.
- Category usage for the option order counts ledger transactions (committed bank rows included) of that kind.
- The no-key case is tested in `BankImportIntegrationTest` (the default test context, without the fake client) rather
  than in `JevSuggestionsIntegrationTest`, whose context has the fake.

## Frontend

- `api/bankImports.ts`: `suggestCategories(id)`; types updated (`SuggestionSource` gains `JEV`, new row fields,
  `assistantAvailable`, `SuggestResponse`). Category type and form gain `hint`.
- **Review page**: when `assistantAvailable`, the import is in review and it has rows Jev would be asked about that
  were never asked in this browser for this import (sessionStorage key per import id), call `/suggest`
  automatically on open; show a banner "Jev is suggesting categories…" with a loader, then "Jev suggested N of M"
  (and the `problem` in a warning when present). Merge the returned rows into the page state except rows the user
  touched locally. An "Ask Jev again" button repeats it. Without a key, nothing changes and a small hint says Jev can be
  enabled with `MANEY_JEV_API_KEY`.
- **Quick review panel** (Modal, full screen on mobile): opens automatically after the suggestions arrive (or with a
  "Quick review" button), on the first `PENDING` row; walks the `PENDING` rows in table order. Shows date, amount,
  description, counterparty; the suggested category pre-selected with its source (Rule / History / Jev 87%, green when
  "sure"); Jev's alternatives as chips with their % (one click picks); a searchable category select; kind switch
  (expense / income / transfer, with the transfer account select as in the row editor); note; tags; "remember as a
  rule" checkbox. Buttons: Accept (Enter), Skip (S), Back (←), Next without deciding (→), Close (Esc); keys 1–3 pick an
  alternative. Accept saves through the existing review session (status ACCEPTED, category, note, tags, remember) and
  moves on; a progress bar "12 of 48". When no `PENDING` rows remain it says so and offers to close.
- Row table / cards: the source badge shows "Jev 87%" for `JEV` rows.
- **Categories page**: a "Hint for Jev" textarea in the category form (helper: "What goes here, in your words. Jev
  uses it with your past transactions to suggest categories.").
- All strings in `it.json` and `en.json`; percentages through `utils/format.ts`.

## Not in this change

- Trade Republic statement format (needs a sample file).
- Asking Jev about transfers or the kind of a row.
