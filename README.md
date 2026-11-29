# Data Toolkit — Android

A native Android app (Kotlin) for working with data on the phone: data cleaning, OCR, invoices,
PDF tools, Excel/CSV, file conversion, web scraping, email extraction, batch processing,
workflows and an analytics dashboard.

## Build the APK

### With GitHub Actions

Push the project to GitHub, open **Actions → Build APK → Run workflow**, then download the APK
from the finished run. If the build fails, the `build-log-and-errors` download lists the errors.

Unit tests and lint also run there. A failure in either does not stop the APK build, so check
their logs too.

### With Android Studio

1. Open the folder that contains `settings.gradle`.
2. Wait for Gradle Sync. The first sync needs internet.
3. Press **Run**, or choose **Build → Build APK(s)**.

### From a terminal

With the Android SDK installed:

```sh
sh gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
sh gradlew testDebugUnitTest   # unit tests
```

## Requirements

- Android Studio Koala (2024.1) or newer, if you use it
- JDK 17
- Android 7.0 (API 24) or newer on the device

## Project structure

```
app/src/main/java/com/prateek/datatoolkit/
    core/                  shared code
    features/<name>/       one folder per feature: ui, domain, data
    navigation/            bottom tab bar
app/src/test/java/         unit tests
docs/ARCHITECTURE.md       layers, dependency rules, limits
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) before adding or moving code.

## Features

Paths are relative to `app/src/main/java/com/prateek/datatoolkit/`.

| Feature | Main code | What it does |
|---|---|---|
| Data Cleaning | `features/datacleaning/` | Trim, normalise, de-duplicate, fill missing values and replace text. Streams large files. |
| OCR | `features/ocr/` | On-device text recognition with Google ML Kit, from camera or gallery. |
| Invoices | `features/invoice/` | Reads invoices and receipts from OCR results. |
| PDF | `features/pdf/` | Merge, split by page range, extract text, turn images into a PDF. |
| Excel / CSV | `features/excel/` | View, edit and convert spreadsheets, with formulas. |
| File conversion | `features/conversion/` | Converts documents, images and audio. |
| Web scraping | `features/scraping/` | Fetches public pages with jsoup and extracts text, links, tables and items. |
| Email extraction | `features/email/` | Finds, validates and de-duplicates email addresses. |
| Batch processing | `features/batch/` | Runs OCR or PDF text extraction on many files in the background (WorkManager). |
| Workflows | `features/workflow/` | Chains steps from other features and saves them. |
| Dashboard | `features/dashboard/` | Totals, success rate, quality and a chart per feature. |

## Where files are saved

Exports go to the phone's public downloads folder, in `Downloads/Output/<Module>/` (for example
`Downloads/Output/PDF/`). Existing files are never overwritten. Android 9 and older ask for the
storage permission first.

## Notes

- Web scraping only reads public pages. It cannot get past logins or run page JavaScript.
- OCR, PDF and spreadsheet processing happen on the device.
- The app keeps a local history of operations for the dashboard. `CacheManager` can also look up
  an earlier result for the same input, but no screen uses that lookup yet.
- The signing key in `app/keystore/` and its default password are in the repository, so anyone
  with the code can sign an update. For a published app, use your own key through the workflow
  secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_PASSWORD`. Changing the key means the
  installed app has to be removed once before the new one can be installed.
- Launcher icons are placeholders. Replace `app/src/main/res/mipmap-*/ic_launcher*.png`.
