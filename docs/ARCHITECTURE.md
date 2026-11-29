# Architecture

One Gradle module (`app`), organised by feature. All paths below are relative to
`app/src/main/java/com/prateek/datatoolkit/`.

## Layout

```
MainActivity.kt        Home screen
ToolkitApp.kt          App start-up (StAX setup for .xlsx, PdfBox, cache cleanup)
navigation/            Bottom tab bar
core/                  Code shared by features
features/<name>/
    ui/                Activities, views, view models
    domain/            Rules and models
    data/              Files, libraries, network, background work
```

A feature only has the layers it needs.

## Dependency rules

```
ui  ->  data  ->  domain
 \________________^
all of them  ->  core
```

1. `core` never imports from `features`.
2. `data` never imports from `ui`.
3. A feature never imports another feature's `ui`. It may reuse another feature's `data` or
   `domain` (for example, Workflow chains scraping, OCR, PDF and cleaning).
4. `domain` should be plain Kotlin, so it can be unit tested without a phone. The one exception
   is `features/workflow/domain/WorkflowModels.kt`, which holds `android.net.Uri` values.

`MainActivity.kt` and `navigation/BottomNav.kt` sit outside the features and open their screens.

Nothing enforces these rules automatically. They are conventions of a single module; check the
imports when you add code.

## Features

| Feature | Layers | Screen logic |
|---|---|---|
| `datacleaning` | ui, domain, data | View model + repository |
| `pdf` | ui, domain, data | View model + repository |
| `excel` | ui, domain, data | In the activity |
| `ocr` | ui, domain, data | In the activity |
| `scraping` | ui, domain, data | In the activity |
| `workflow` | ui, domain, data | In the activity |
| `batch` | ui, data | In the activity and `BatchWorker` |
| `conversion` | ui, data | In the activity |
| `email` | ui, domain | In the activity |
| `invoice` | ui, domain | In the activity |
| `dashboard` | ui | In the activity |

Data Cleaning and PDF follow the full pattern. The other screens are split into layers but their
activities still run the work themselves. Move them over one at a time, when you next change them.

## Screen pattern: view model + repository

```
Activity  -- user action -->  ViewModel  -- call on a background thread -->  Repository
Activity  <-- StateFlow ----  ViewModel  <-- result or error -------------   Repository
```

- **Activity** reads the form, draws the state and opens system pickers.
- **ViewModel** owns a `StateFlow` of one UI state object and a `Channel` for one-off messages.
  It starts jobs, reports progress and handles cancellation. It survives screen rotation.
- **Repository** does all file access. Its functions block, so the view model calls them from
  `Dispatchers.IO` or `Dispatchers.Default`.
- **Domain** code holds the rules (for example `DataCleaner`, `PageRange`).

To convert another screen, copy the shape of `features/pdf`.

## How big files are handled (Data Cleaning)

The earlier version kept the whole file, and several copies of it, in memory and put the text on
screen. Now:

1. The picked file is copied to the app cache and converted to a working CSV, one row at a time.
2. The screen shows a short preview, never the whole file.
3. `DataCleaner` reads the working CSV row by row and writes the cleaned rows to another file.
   Steps that need to see all rows first (such as column type detection) read the file again.
4. Duplicate detection stores a fixed-size digest per row instead of the row itself.
5. Export streams the cleaned file into CSV, JSON, TXT or XLSX.

### Limits

| Limit | Value | Defined in |
|---|---|---|
| Rows | 1,000,000 | `CleaningRepository.MAX_ROWS` |
| CSV, TSV, JSON, text input | 200 MB | `CleaningRepository.MAX_TEXT_BYTES` |
| Excel input | 50 MB | `CleaningRepository.MAX_XLSX_BYTES` |
| Excel export | 2,000,000 cells | `CleaningRepository.MAX_XLSX_CELLS` |
| Columns per row | 2,000 | `core/table/CsvReader.kt` |

Some other limits keep the screen responsive: pasted text is capped, per-column rule cards are
limited to 40 columns, and similar-row (fuzzy) duplicate removal only runs on small tables.

A phone with little memory can still refuse a very large job. The app then shows an error
message that suggests splitting the file or exporting as CSV.

## Shared code (`core/`)

| Package | Contents |
|---|---|
| `table` | Streaming CSV and JSON readers and writers, `TableSource`, row digests |
| `database` | Room database: operation history and saved workflows |
| `storage` | Saving to `Downloads/Output/<Module>/` |
| `io` | Safe copying of picked files, size limits, camera capture |
| `security` | CSV formula-injection guard, masking of personal data in history |
| `xml` | Checks on XML inside Office files before parsing |
| `network` | URL safety checks, retry with backoff |
| `quality` | 0-100 quality scores |
| `export` | Word (.docx) reading and writing |
| `image` | Memory-safe bitmap decoding |
| `math` | Arithmetic shared by formulas and invoices |
| `ui` | Small view helpers |

## Adding a feature

1. Create `features/<name>/ui` and add `domain` and `data` when there is something to put there.
2. Put rules in `domain`, file and network access in `data`.
3. Save output through `core/storage/OutputStorage`.
4. Register the activity in `AndroidManifest.xml`.
5. Add unit tests for the domain code under `app/src/test/java`.
