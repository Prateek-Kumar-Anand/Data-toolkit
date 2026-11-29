package com.prateek.datatoolkit.features.datacleaning.domain

import com.prateek.datatoolkit.core.math.MathEngine

/** Case-normalization modes, usable both globally and as a per-column override. */
enum class CaseMode { NONE, LOWER, UPPER, TITLE }

/** Data types Data Cleaning can auto-detect a column as, and validate its cells against. */
enum class ColumnType { TEXT, NUMBER, EMAIL, PHONE, URL, DATE, CURRENCY, BOOLEAN }

/** What to do with a cell that fails validation (bad email, unparseable date, out-of-range
 * number, ...). FLAG never touches the data - it only shows up in the report. BLANK clears
 * just that cell. REMOVE_ROW drops the whole row. Defaults to FLAG everywhere so nothing is
 * ever changed or removed unless the user opts in. */
enum class InvalidAction { FLAG, BLANK, REMOVE_ROW }

/** How blank cells are handled. NONE leaves them blank. FILL uses the column's (or the
 * global) fill value. FLAG counts them in the report without changing anything. REMOVE_ROW
 * drops any row with a blank in a required column (or any column, if none are named). */
enum class MissingValueStrategy { NONE, FILL, FLAG, REMOVE_ROW }

/**
 * Per-column overrides. Any null field falls back to the matching global [CleaningOptions]
 * value, so a column only needs to specify what makes it different from the rest of the table.
 */
data class ColumnRule(
    val skip: Boolean = false, // leave this column completely untouched by every cleaning step
    val standardizeCase: CaseMode? = null,
    val fillMissingWith: String? = null,
    val expectedType: ColumnType? = null, // explicit type for validation; null = auto-detect
    val invalidAction: InvalidAction? = null, // overrides the global invalidAction for this column
    val numericMin: Double? = null, // overrides the built-in name-based range heuristic (e.g. "age")
    val numericMax: Double? = null,
    val calculatedFrom: CalculatedColumnRule? = null // Basic Calculations: set this column from a formula
)

/**
 * Defines a column's value as a computed formula over two OTHER columns instead of being
 * cleaned in place - Data Cleaning's "Basic Calculations" feature, e.g. an "Amount" column
 * set from "Quantity" × "Unit Price". Runs after normal per-cell cleaning (see [DataCleaner]'s
 * Stage 1.5), so it reads already-cleaned values from its two source columns. A row where
 * either source can't be read as a number leaves this column's existing value alone for that
 * row - never guesses - regardless of [overwriteExisting].
 */
data class CalculatedColumnRule(
    val sourceColumnA: String,
    val operator: MathEngine.Operator,
    val sourceColumnB: String,
    val overwriteExisting: Boolean = true, // false = only fill cells that were already blank
    val decimals: Int = 2
)

/** A user-defined search/replace rule, scoped to one column or every column. */
data class ReplaceRule(
    val find: String,
    val replaceWith: String,
    val isRegex: Boolean = false,
    val ignoreCase: Boolean = false,
    val column: String? = null // null = every column
)

/** A cell whose value didn't match its column's expected/detected type, or failed a
 * validation rule (out-of-range number, unparseable date, ...). */
data class InvalidCell(
    val rowIndex: Int, // index into the original input rows, before any cleaning
    val column: String,
    val value: String,
    val expectedType: ColumnType,
    val reason: String = ""
)

/** Options the user can toggle in the Data Cleaning screen. */
data class CleaningOptions(
    val trimWhitespace: Boolean = true,
    val collapseInnerSpaces: Boolean = true,
    val removeDuplicateRows: Boolean = true,
    val standardizeCase: CaseMode = CaseMode.NONE,
    val removeEmptyRows: Boolean = true,
    val removeUnwantedChars: Boolean = false,
    val fillMissingWith: String? = null, // used when missingValueStrategy == FILL

    // Smarter duplicate detection: empty = compare the whole row; otherwise only these
    // column(s) decide whether two rows are "the same". Three passes run in order when
    // removeDuplicateRows is on: exact match, then (if fuzzyDedupe) trim+lowercase-normalized
    // match, then (if fuzzySimilarityDedupe) Levenshtein-similarity near-duplicate match.
    val dedupeKeyColumns: List<String> = emptyList(),
    val fuzzyDedupe: Boolean = false,
    val fuzzySimilarityDedupe: Boolean = false,
    val fuzzySimilarityThreshold: Double = 0.92,

    // Per-column overrides, keyed by header name.
    val columnRules: Map<String, ColumnRule> = emptyMap(),

    // User-defined find/replace cleanup, applied first, per cell.
    val replaceRules: List<ReplaceRule> = emptyList(),

    // Type detection & validation: an explicit ColumnRule.expectedType overrides auto-detection.
    // Used both to decide which semantic cleaner (below) applies to a column, and to flag any
    // remaining type mismatches (currently just URL, the one type without its own cleaner).
    val flagInvalidCells: Boolean = true,

    // Semantic cleaning toggles - each defaults on, and each only ever touches columns whose
    // detected/declared type matches (an EMAIL column is never touched by phone rules, etc).
    val normalizeEmails: Boolean = true,
    val normalizePhones: Boolean = true,
    val standardizeDates: Boolean = true,
    val dateOrderHint: DateOrderHint = DateOrderHint.AUTO,
    val cleanCurrency: Boolean = true,
    val validateNumericRanges: Boolean = true,
    val normalizeBooleans: Boolean = true,
    val booleanOutputFormat: BooleanFormat = BooleanFormat.YES_NO,

    // What happens to a cell/row that fails validation (see [InvalidAction]). Per-column
    // ColumnRule.invalidAction overrides this for that column.
    val invalidAction: InvalidAction = InvalidAction.FLAG,

    // How blank cells are handled (see [MissingValueStrategy]). requiredColumns scopes
    // REMOVE_ROW to specific columns; empty = any column counts.
    val missingValueStrategy: MissingValueStrategy = MissingValueStrategy.FILL,
    val requiredColumns: List<String> = emptyList()
)
