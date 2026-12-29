# Content format

All course data is JSON in `content/`. The Android app packages the folder as assets, the web build bundles it, and both test suites read the same files. The Android loader rejects unknown fields.

| File | Contents |
|---|---|
| `manifest.json` | `version`, `datasets` (file), `units` (files, in course order within each track), `exams` (file) |
| `datasets.json` | `version`, `datasets[]` |
| `units/uNN.json`, `units/aNN.json`, `units/bNN.json` | one unit of the SQL, data analyst or Power BI track |
| `exams.json` | `version`, `exams[]`, in unlock order within each track |
| `grading-cases.json` | shared grader test cases (not packaged in the apps) |
| `dax-cases.json` | shared DAX interpreter cases (not packaged in the apps) |
| `answer-cases.json` | for every SQL task, other right answers and plausible wrong ones (not packaged in the apps) |
| `progress-cases.json` | shared merge, XP, streak, star and unlocking cases (not packaged in the apps) |

## Dataset

| Field | Meaning |
|---|---|
| `id`, `description` | name used by exercises; text shown in the schema viewer |
| `schema` | `CREATE TABLE` statements |
| `data` | `INSERT` statements |
| `variants[]` | `id` and `sql` run after `data` to change the rows, for catching hard-coded answers |
| `model` | Power BI only: `relationships[]` (`from` the many side, `to` the one side, as `Table[Column]`), `dateTable`, `dateColumns`, `sortBy` |

## Unit

`version`, `id`, `title`, `card` (`text`, optional `example` in SQL or DAX, optional `note`), `exercises` (5 to 7), optional `tryIt` (3 to 6 steps in Power BI Desktop), optional `track` (`sql`, the default, `analyst` or `powerbi`) and optional `advice` (quiet text such as "Uses GROUP BY (SQL unit 4)"; never a lock). A unit unlocks when the previous one of its track is solved and any exam ending there is passed; the first unit of each track is open from the start.

## Exam

`id`, `title`, `minutes`, `passPercent`, `units` (must be solved first; the last one decides where the exam sits), `xp`, `questions` (exercises), optional `track`.

## Exercise fields

| Field | Used by | Meaning |
|---|---|---|
| `id` | all | unique and permanent |
| `type` | all | `write`, `blank`, `fix`, `choice`, `number`, `dax`, `build`, `order` |
| `prompt` | all | the task; state the order if order matters |
| `dataset` | all | default `shop` |
| `explain` | all | shown when correct and in exam review |
| `hint` | unit exercises | shown on request |
| `solution` | write, blank, fix; optional for number | reference SQL; for `number` it returns one value, which tests compare with `answer` |
| `answer`, `tolerance`, `unit` | number | the value, the accepted distance from it (default 0.0000001) and a label such as `%` |
| `traps[]` | number | `value`, optional `tolerance`, `feedback`: typical wrong results; none may overlap the answer |
| `data` | any | query whose result is shown as a table with the question |
| `chart` | choice, number | see below |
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

## Power BI

The data is the dataset `retail`; set `dataset` on every exercise. The website offers its base tables as `data/<Table>.csv`, generated from `datasets.json` at build time.

| Field | Used by | Meaning |
|---|---|---|
| `solution` | dax | reference measure, `Name = expression` |
| `rows`, `filters[]` | dax | the column on the matrix rows (empty for one value) and `{column, values}` filters on the visual |
| `measures[]` | dax | `{name, dax}` already in the model |
| `starter`, `mistakes[]`, `require` | dax | as for SQL; patterns apply to the measure without comments |
| `slots[]` | build | 2 to 5 boxes: `id`, `label`, `options[]` of `text`, `why` and optional `sql`, `chart` |
| `answers[]` | build | every accepted combination, as option indices in box order |
| `preview` | build | `from`, `kind` (slot with `chart` options), `x`, `y` (slots with `sql` options), optional `need` |
| `steps[]` | order | `text` and `why` (why it cannot come too early), in an accepted order |
| `orders[]` | order | other accepted orders, as indices |
| `start` | order | the order first shown; must not be accepted |

Check names and behaviour against Microsoft Learn and record the page in [POWERBI-SOURCES.md](POWERBI-SOURCES.md). The data model shows every table with all rows, so a question never depends on anything out of reach.

A DAX case has `id`, `dax`, optional `dataset`, `rows`, `filters`, `measures`, and `expect`: `rows` and `total`, or `error` (a code) with `includes`. Expected values come from SQL (`sql`, `totalSql`) or hand calculation, never from the interpreter.

## Charts

`chart` has `kind` (`bar`, `line`, `scatter`, `histogram`), `title`, `x` and `y` (axis names), `sql` (two columns: label or x, then y) and optional `yMin`. Values always come from the dataset, so they cannot drift. Bar axes start at 0 unless `yMin` is set, which is only for questions about a misleading chart. Keep bar charts to 6 bars and others to 80 points. A histogram query returns one row per bin, empty bins included. Screen readers get the title, axes and values, so the description must not state the answer beyond what the picture shows.

## Numbers

A typed answer may use a decimal point or comma, spaces and a trailing `%`. Thousands separators and words are refused, and `1,250` is refused as ambiguous. Such refusals do not count as tries. State the rounding in the prompt and allow for it in `tolerance`; avoid answers that fall halfway between two roundings.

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

Number:

```json
{ "id": "x-5", "type": "number", "dataset": "product", "prompt": "What percentage of users bought? Round to 1 decimal.",
  "solution": "SELECT 100.0 * COUNT(DISTINCT user_id) / (SELECT COUNT(*) FROM users) FROM orders WHERE status = 'paid'",
  "answer": 31.0, "unit": "%", "tolerance": 0.05,
  "traps": [ { "value": 36.9, "feedback": "Divide by all users, not by orders." } ],
  "hint": "Buyers over users.", "explain": "62 of 200 users." }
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
| Numbers | `NOT_A_NUMBER`, `AMBIGUOUS_NUMBER`, `WRONG_NUMBER`, `TYPICAL_MISTAKE` |
| Input | `EMPTY_INPUT`, `MULTIPLE_STATEMENTS`, `NOT_A_QUERY`, `WRONG_CHOICE` |
| SQL errors | `SYNTAX_ERROR`, `UNKNOWN_TABLE`, `UNKNOWN_COLUMN`, `AMBIGUOUS_COLUMN`, `UNKNOWN_FUNCTION`, `MISUSED_AGGREGATE`, `CONSTRAINT_VIOLATION`, `SQL_ERROR` |
| Limits | `TIMEOUT`, `ROW_LIMIT` |
| Results | `NULL_COMPARISON`, `MISSING_GROUP_BY`, `WRONG_COLUMN_COUNT`, `WRONG_COLUMN_NAMES`, `EXTRA_ROWS`, `MISSING_ROWS`, `DUPLICATE_ROWS`, `WRONG_ORDER`, `WRONG_VALUES`, `HARDCODED` |
| DAX, build and order | `UNKNOWN_MEASURE`, `NAKED_COLUMN`, `UNSUPPORTED`, `DAX_ERROR`, `WRONG_ROWS`, `WRONG_TOTAL`, `SAME_ON_EVERY_ROW`, `NEEDS_DIVIDE`, `WRONG_SLOT` |
| Changes and technique | `NO_CHANGE`, `WRONG_STATE`, `TRANSACTION_OPEN`, `INDEX_NOT_USED`, `MISSING_TECHNIQUE` |

## Grading cases

`answer-cases.json` has `exercises[]` with `exercise` (an id), `right[]` and `wrong[]`; an answer is a query, or the list of fills of a blank. Add to it with every new exercise.

`cases[]`, each with `id`, either `exercise` (an id) or `inline` (a full exercise), one of `sql`, `blanks`, `choice` (option index) or `text` (a typed number, a measure, or option or step indices such as `1,0,2`), the expected `code`, and optionally `includes` / `excludes`: text the feedback message must or must not contain, and `tipless` for cases that must give no tip. `charts[]` (`id`, `dataset`, `chart`, `yTicks`, `description`) checks that both platforms lay out and describe a chart alike.
