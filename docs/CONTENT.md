# Content format

All course data is JSON in `content/`. The Android app packages the folder as assets, the web build bundles it, and both test suites read the same files. The Android loader rejects unknown fields.

| File | Contents |
|---|---|
| `manifest.json` | `version`, `datasets` (file), `units` (files, in course order), `exams` (file) |
| `datasets.json` | `version`, `datasets[]` |
| `units/uNN.json` | one unit |
| `exams.json` | `version`, `exams[]`, in unlock order |
| `grading-cases.json` | shared grader test cases (not packaged in the apps) |
| `progress-cases.json` | shared merge, XP, streak, star and unlocking cases (not packaged in the apps) |

## Dataset

| Field | Meaning |
|---|---|
| `id`, `description` | name used by exercises; text shown in the schema viewer |
| `schema` | `CREATE TABLE` statements |
| `data` | `INSERT` statements |
| `variants[]` | `id` and `sql` run after `data` to change the rows, for catching hard-coded answers |

## Unit

`version`, `id`, `title`, `card` (`text`, `example` SQL, optional `note`) and `exercises` (5 to 7). A unit unlocks when the previous one is solved and any exam ending there is passed.

## Exam

`id`, `title`, `minutes`, `passPercent`, `units` (must be solved first; the last one decides where the exam sits), `xp`, `questions` (exercises).

## Exercise fields

| Field | Used by | Meaning |
|---|---|---|
| `id` | all | unique and permanent |
| `type` | all | `write`, `blank`, `fix`, `choice` |
| `prompt` | all | the task; state the order if order matters |
| `dataset` | all | default `shop` |
| `explain` | all | shown when correct and in exam review |
| `hint` | unit exercises | shown on request |
| `solution` | write, blank, fix | reference SQL |
| `starter` | fix | the broken query |
| `template`, `blanks` | blank | SQL with `___` gaps, and their answers |
| `options[]` | choice | `text`, `why`, `correct` (exactly one) |
| `sql`, `verify` | choice | SQL shown; `rows` or `rowCount` checks the correct option against it |
| `ordered` | write, blank, fix | row order is graded |
| `checkNames` | write, blank, fix | column names are graded |
| `state[]` | data changes | tables compared after the script |
| `planQuery` | index tasks | this query's plan must search an index afterwards |
| `require` | write, blank, fix | `pattern` (regex on the query, lower-cased, strings blanked) and `message` |
| `mistakes[]` | write, blank, fix | `pattern` (regex) and `feedback`, shown when a wrong answer matches |
| `allowEmpty` | write, blank, fix | the expected result may be empty |

## Examples

Write:

```json
{ "id": "x-1", "type": "write", "prompt": "Show the 3 most expensive products, most expensive first.",
  "solution": "SELECT name, price FROM products ORDER BY price DESC LIMIT 3", "ordered": true,
  "hint": "Sort descending, then limit.", "explain": "ORDER BY runs before LIMIT." }
```

Fill in the blank:

```json
{ "id": "x-2", "type": "blank", "prompt": "List each country once.",
  "template": "SELECT ___ country FROM customers", "blanks": ["DISTINCT"],
  "solution": "SELECT DISTINCT country FROM customers",
  "hint": "One keyword.", "explain": "DISTINCT removes repeated rows." }
```

Fix:

```json
{ "id": "x-3", "type": "fix", "prompt": "List customers without an email.",
  "starter": "SELECT name FROM customers WHERE email = NULL",
  "solution": "SELECT name FROM customers WHERE email IS NULL",
  "hint": "Test for NULL.", "explain": "= never matches NULL." }
```

Multiple choice:

```json
{ "id": "x-4", "type": "choice", "prompt": "How many rows?", "sql": "SELECT DISTINCT category FROM products",
  "verify": "rowCount",
  "options": [ { "text": "9", "why": "That counts every product." },
               { "text": "4", "why": "Four categories.", "correct": true },
               { "text": "1", "why": "One row per distinct value." } ],
  "explain": "DISTINCT works on result rows." }
```

## Feedback codes

Stable strings used by the grader and `grading-cases.json`.

| Group | Codes |
|---|---|
| Accepted | `CORRECT` |
| Input | `EMPTY_INPUT`, `MULTIPLE_STATEMENTS`, `NOT_A_QUERY`, `WRONG_CHOICE` |
| SQL errors | `SYNTAX_ERROR`, `UNKNOWN_TABLE`, `UNKNOWN_COLUMN`, `AMBIGUOUS_COLUMN`, `UNKNOWN_FUNCTION`, `MISUSED_AGGREGATE`, `CONSTRAINT_VIOLATION`, `SQL_ERROR` |
| Limits | `TIMEOUT`, `ROW_LIMIT` |
| Results | `NULL_COMPARISON`, `MISSING_GROUP_BY`, `WRONG_COLUMN_COUNT`, `WRONG_COLUMN_NAMES`, `EXTRA_ROWS`, `MISSING_ROWS`, `DUPLICATE_ROWS`, `WRONG_ORDER`, `WRONG_VALUES`, `HARDCODED` |
| Changes and technique | `NO_CHANGE`, `WRONG_STATE`, `TRANSACTION_OPEN`, `INDEX_NOT_USED`, `MISSING_TECHNIQUE` |

## Grading cases

`cases[]`, each with `id`, either `exercise` (an id) or `inline` (a full exercise), one of `sql`, `blanks` or `choice` (option index), the expected `code`, and optionally `includes` / `excludes`: text the feedback message must or must not contain.
