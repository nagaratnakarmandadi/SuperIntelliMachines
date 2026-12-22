# Meridian Expense Claim Auditor — Team Ownership & Collaboration Guide

**Repository:** `https://github.com/nagaratnakarmandadi/SuperIntelliMachines`  
**Stack:** Java 21, Spring Boot 3.5.13, Spring Data JPA + H2 (default) / MySQL 8 (`mysql` profile), Thymeleaf, Bootstrap 5, Apache PDFBox, OpenPDF, Gemini Multimodal API  
**Golden Rule:** **AI only reads receipts and translates notes. Java makes every policy decision.**

---

## 1. End-to-End Flow & Ownership

```
[1. Upload]              [2. AI Extraction]           [3. Policy Audit]
Member 4 (UI)       ──►  Member 2 (AI)           ──►  Member 3 (Policy)
Nagaratnakar (API)       GeminiReceiptExtractor       PolicyAuditEngine + PolicyService
   │                        │                            │
   ▼                        ▼                            ▼
claim-new.html           Reads JPG/PNG/PDF            Checks P1–P12 + Custom Rules
ClaimController          Hindi/Telugu/Mixed           Month-wide duplicates & daily caps
                         Never guesses blurry data    Outputs 1 outcome + reason per line
                                                         │
                                                         ▼
[5. Export]              [4. Finance Review]
Nagaratnakar        ◄──  Member 4 (UI) + Nagaratnakar (Controllers)
CsvReportService         claims.html / claim-detail.html
PdfReportService         Inline edit + Re-audit + 1-tap Approve/Reject/Needs Info
```

| Step | What Happens | Primary Owner | Supporting Owner |
| :--- | :--- | :--- | :--- |
| **1. Upload** | Anita uploads photos/PDFs, trip info, and employee note | **Member 4** (`claim-new.html`) | **Nagaratnakar** (`ClaimController`, `ClaimService`) |
| **2. Extraction** | Receipt image/PDF is parsed into structured line items + translated note | **Member 2** (`GeminiReceiptExtractor`) | — |
| **3. Policy Audit** | Rules P1–P12, duplicates, daily totals, and custom rules are evaluated | **Member 3** (`PolicyAuditEngine`, `PolicyService`) | — |
| **4. Review & Edit** | Anita inspects side-by-side preview, fixes blurry fields, approves/rejects/requests info | **Member 4** (`claims.html`, `claim-detail.html`, `policy.html`) | **Nagaratnakar** (`ClaimController`, `PolicyController`) |
| **5. Month-End Export** | Claimed vs. approved totals per employee exported to CSV or PDF | **Nagaratnakar** (`ReportController`, `CsvReportService`, `PdfReportService`) | **Member 4** (`reports.html`) |

---

## 2. Team & Module Breakdown

### 1) Nagaratnakar — `feature/backend-api`
* **Owned Files:**
  * `src/main/java/com/meridian/auditor/controller/ClaimController.java`
  * `src/main/java/com/meridian/auditor/controller/PolicyController.java`
  * `src/main/java/com/meridian/auditor/controller/ReportController.java`
  * `src/main/java/com/meridian/auditor/controller/GlobalViewAdvice.java`
  * `src/main/java/com/meridian/auditor/service/ClaimService.java`
  * `src/main/java/com/meridian/auditor/service/export/CsvReportService.java`
  * `src/main/java/com/meridian/auditor/service/export/PdfReportService.java`
  * `src/main/java/com/meridian/auditor/repository/*` (coordinate before changing!)
  * `src/main/java/com/meridian/auditor/entity/*` (shared — see Section 3!)
* **How It Works (Plain English):**
  * `ClaimController` receives uploaded photos/PDFs and sends them to `ClaimService`, which saves files under `./uploads`, calls Member 2's extractor, stores the extracted `ExpenseLineItem`s in the database (H2 by default, or MySQL with the `mysql` profile), and triggers Member 3's `PolicyAuditEngine`.
  * `PolicyController` saves updated limits or custom rules and re-runs the audit across all claims.
  * `ReportController` aggregates per-employee totals via `ClaimService.getMonthlySummaries` and calls `CsvReportService` / `PdfReportService` (OpenPDF) to stream downloadable reports.
* **What Is Finished:**
  * Full CRUD for claims, line-item editing, 1-tap Approve/Reject/Request Info decisions, policy limit & dynamic rule endpoints, file serving (`/uploads/...`), and CSV + PDF exports.
  * Safe path-traversal check on `resolveReceiptPath`.
* **What Is Missing or Weak:**
  * **Line-item management gaps:** Anita can edit an existing line item on `/claims/{id}`, but cannot **add a missing line item** to an existing claim or **delete a wrong split line** without deleting the whole claim.
  * **Approval workflow guardrails:** `decideClaim` does not currently block approving a claim that still has `NEEDS_INFO` or `POSSIBLE_DUPLICATE` items, nor record who approved (`manager` vs `finance head`) or timestamp of decision.
  * **Re-upload / replacement:** Cannot upload a clearer replacement receipt to an existing `NEEDS_INFO` claim without creating a new claim.
  * **Test coverage:** Only 1 happy-path integration test (`AuditorIntegrationTest`) exists; no unit tests for `CsvReportService` (escaping/quotes), `PdfReportService`, `ClaimService` file-upload errors, or `ClaimController` invalid inputs.
* **Next Tasks (4):**
  1. Add endpoints in `ClaimController` / `ClaimService` to **add a line item**, **delete a line item**, and **attach a replacement receipt** to an existing claim (then re-run `auditAllClaims()`).
  2. Track `decidedAt` / `financeHeadApproved` on `ExpenseClaim` and add a clear warning or guard when approving a claim that still has `NEEDS_INFO` or `requiresFinanceHead` unchecked.
  3. Add unit tests for `CsvReportService`, `PdfReportService`, and `ClaimService` (including duplicate upload handling and invalid file types/missing claim IDs).
  4. Add an employee-level filter & search endpoint on `/claims` (filter by employee name/ID or audit outcome such as `POSSIBLE_DUPLICATE` / `NEEDS_INFO`).

---

### 2) Member 2 — `feature/ai-extraction`
* **Owned Files:**
  * `src/main/java/com/meridian/auditor/service/ai/GroqReceiptExtractor.java`
  * `src/main/java/com/meridian/auditor/service/ai/GeminiReceiptExtractor.java`
  * `src/main/java/com/meridian/auditor/service/ai/ReceiptExtractionSupport.java`
* **How It Works (Plain English):**
  * When `GEMINI_API_KEY` is set, `GeminiReceiptExtractor` sends the uploaded image or PDF bytes (plus the employee's note) to Gemini (`gemini-3.8-flash`) and asks for strict JSON containing vendor, bill number, date, category, GST breakdown, amount in figures & words, language detected, and English translations.
  * It instructs Gemini **never to guess** blurry or cut-off numbers/dates and instead put them in `unreadableFields`.
  * When `GEMINI_API_KEY` is empty (or the API call fails), it falls back to `extractOfflineFallback`: trying PDFBox text extraction for text-based PDFs and otherwise marking unreadable fields as `null` (`Needs info`) with an `"offline mode"` warning — never returning guessed or sample values.
* **What Is Finished:**
  * Live Gemini REST client call (`RestClient`) with JSON response mode and prompt covering Hindi/Telugu/mixed bills, line-item splitting, GST breakdown, and words-vs-figures extraction.
  * PDFBox text extraction fallback for text-based PDFs and safe `offline mode` fallback when extraction fails or `GEMINI_API_KEY` is missing.
* **What Is Missing or Weak:**
  * **Live Gemini path is UNTESTED:** `callGeminiApi` has not been verified yet with a real `GEMINI_API_KEY` or mocked `RestClient` unit test.
  * **Multi-page / scanned PDFs offline:** PDFBox `PDFTextStripper` returns empty text on scanned image-only PDFs, and Gemini live mode has size/token considerations for large multi-page PDFs.
  * **Offline regex parser is fragile:** `parsePlainTextReceipt` only extracts 1 item (`List.of(item)`), does not split mixed hotel+alcohol PDFs, and does not parse `amountInWords` from PDF text.
  * **Rate limiting / retries:** No retry on transient 429/503 responses from Gemini, and raw API failure details are only logged (`log.warn`) rather than surfaced cleanly to Anita on the UI.
* **Next Tasks (5):**
  1. Write unit tests for `GeminiReceiptExtractor` using `MockRestServiceServer` (mocking Gemini JSON responses, code-fence stripping, and API error fallback) plus tests for `parsePlainTextReceipt`.
  2. Test `GeminiReceiptExtractor` with a real `GEMINI_API_KEY` against real Hindi, Telugu, mixed-language, blurry, and multi-line hotel photos/PDFs, and tune the prompt based on actual outputs.
  3. Upgrade `parsePlainTextReceipt` to extract `amountInWords` and handle multi-line PDF bills (e.g., hotel room + minibar) even when offline.
  4. Handle scanned PDFs cleanly (e.g., render pages to PNG via PDFBox `PDFRenderer` if a PDF exceeds inline limits or needs per-page preview) and surface an extraction warning banner if Gemini fell back to manual entry.
  5. Add multi-page scanned PDF rendering via PDFBox `PDFRenderer` if large PDFs need page-by-page extraction.

---

### 3) Member 3 — `feature/policy-engine`
* **Owned Files:**
  * `src/main/java/com/meridian/auditor/service/policy/PolicyAuditEngine.java`
  * `src/main/java/com/meridian/auditor/service/policy/PolicyService.java`
  * `src/test/java/com/meridian/auditor/service/policy/PolicyAuditEngineTest.java`
* **How It Works (Plain English):**
  * `PolicyService` loads the editable limits (`PolicySettings`) and user-created rules (`DynamicRule`) from the database and maps cities to Tier 1, Tier 2, or Tier 3.
  * `PolicyAuditEngine` loops through all claims in chronological order with "month-wide memory": it tracks duplicate image hashes, bill numbers, and `(vendor, date, amount)` tuples across all claims, adds up daily meal/local-travel/laundry totals per employee, checks hotel GSTIN/name/breakfast overlap, flags words-vs-figures mismatches, runs custom rules, and gives every line item one outcome (`WITHIN_POLICY`, `OVER_LIMIT`, `NEEDS_INFO`, `POSSIBLE_DUPLICATE`, `NOT_REIMBURSABLE`) with an English reason.
* **What Is Finished:**
  * All starter rules **P1–P12** implemented deterministically in Java.
  * Whole-word regex matching for non-reimbursable keywords (so `"bar"` does not falsely match `"Darbar"`).
  * Month-wide duplicate detection, daily cap summing across claims, dynamic rule evaluation, and 6 unit tests in `PolicyAuditEngineTest`.
* **What Is Missing or Weak:**
  * **Duplicate detection across timezones/formats & near-duplicates:** Currently matches exact SHA-256 hash, exact `(vendor, billNumber)`, or exact `(vendor, date, amount)`. Slightly cropped re-photos of the same bill with missing bill number and ₹1 OCR rounding difference won't be flagged.
  * **Hotel over-limit GST math:** When a hotel room is over cap, `PolicyAuditEngine` scales `amountInclGst` proportionally (`allowedExcl / baseAmount`), which may differ slightly if multiple tax slabs apply.
  * **City matching:** `PolicyService.matchesCityList` uses `normalizedCity.contains(c)`, so a short city name could accidentally match a substring of another town.
  * **Missing unit tests:** No dedicated unit tests yet for `PolicyService` city tier edge cases, P2 `₹1,000/month` no-receipt cap overflow, P5 client meal missing attendees, P7 train `1AC` vs `2AC`, or P8 laundry on `> 3` nights (`4` nights passing vs `<= 3` failing).
* **Next Tasks (4):**
  1. Add unit tests in `PolicyAuditEngineTest` covering P2 monthly no-receipt cap, P5 missing attendees, P7 train 1AC rejection, P8 4-night laundry pass, and `PolicyService` city tier matching.
  2. Tighten city-tier matching in `PolicyService.resolveCityTier` to word/token matching instead of raw `.contains()`.
  3. Improve near-duplicate detection in `PolicyAuditEngine` (e.g., flag same employee + same date + same amount within ±₹2 even if vendor spelling differs slightly).
  4. Support date-window filtering / month-scoped duplicate rules vs. cross-month duplicate checks clearly in the reason text (e.g., showing the exact conflicting receipt filename and date).

---

### 4) Member 4 — `feature/ui`
* **Owned Files:**
  * `src/main/resources/templates/fragments/nav.html`
  * `src/main/resources/templates/claims.html`
  * `src/main/resources/templates/claim-new.html`
  * `src/main/resources/templates/claim-detail.html`
  * `src/main/resources/templates/policy.html`
  * `src/main/resources/templates/reports.html`
  * `src/main/java/com/meridian/auditor/service/SampleDataService.java`
  * `src/test/java/com/meridian/auditor/AuditorIntegrationTest.java` (UI flow tests)
* **How It Works (Plain English):**
  * Thymeleaf templates render the 4 main screens for Anita: Review Queue (`/claims`), Upload Receipts (`/claims/new`), Split Receipt & Line Review (`/claims/{id}`), Editable Policy Studio (`/policy`), and Month-End Reports (`/reports`).
  * `SampleDataService` generates 12 PNG and PDF sample receipts in `./sample-receipts/` on startup and provides the 1-click **"Load 12-Receipt Demo Pack"** flow so anyone can demo all edge cases immediately.
* **What Is Finished:**
  * All 5 Thymeleaf pages + shared navbar fragment, KPI summary cards, outcome badges, side-by-side image/PDF preview with editable line-item forms, 1-tap decision bar, policy editor, custom rule builder, and export buttons.
  * 12 synthetic sample receipt files covering hotel split, breakfast overlap, Hindi/Telugu meals, blurry bill, words mismatch, duplicate cab, stale bill, client dinner, flight > ₹10k, short-trip laundry, and missing GSTIN.
* **What Is Missing or Weak:**
  * **Sample receipts are synthetic English graphics:** `SampleDataService` draws English text labels like `[HINDI RECEIPT]` and `[TELUGU / MIXED]` on PNGs instead of real Devanagari/Telugu script receipts (because `SansSerif`/`HELVETICA` in Java2D/PDFBox needs Unicode fonts for Devanagari/Telugu).
  * **UX polish on `/claims/{id}`:** Multiple line items all have separate `<form>` blocks without visually linking each line item to the specific receipt file it came from; also `unreadableFields` aren't highlighted with red/yellow input borders on the exact missing field.
  * **Missing demo script & unseen-receipt test checklist:** No written 3-minute live demo script yet for the judges (showing: load receipts -> edit policy limit -> add new rule -> upload unseen receipt).
  * **No upload confirmation / loading spinner:** Uploading multiple receipts with live Gemini calls can take 5–15 seconds, so the upload button needs a loading spinner to prevent double clicks.
* **Next Tasks (4):**
  1. Highlight missing/unreadable fields (`unreadableFields` or `amountInWords != amountInFigures`) directly on the inputs in `claim-detail.html` and display which receipt filename each line item came from.
  2. Add a loading spinner on `/claims/new` when submitting receipts and add a **"Claimed vs. Approved by Employee"** quick widget on `/claims`.
  3. Collect or create 3–4 realistic phone-photo receipts (including actual Hindi/Telugu text, a crumpled/blurry bill, and an unseen test receipt) to test alongside the 12 starter-pack files.
  4. Write a step-by-step **Demo Script** (in `DEMO.md` or README) covering: upload -> fix blurry field -> 1-tap approve/request info -> edit a policy limit -> add a custom rule -> run an unseen receipt -> export CSV/PDF.

---

## 3. Shared Files (Coordinate Before Editing!)

**Nobody changes these files without telling the whole team in chat first**, because changes here can break everyone else's branches or merge cleanly only once:

* `pom.xml`
* `src/main/resources/application.properties`
* `src/test/resources/application-test.properties`
* `src/main/java/com/meridian/auditor/ExpenseAuditorApplication.java`
* `.gitignore` and `.env.example`
* **All DTOs:**
  * `src/main/java/com/meridian/auditor/dto/ExtractedReceiptData.java` (contract between Member 2 & Nagaratnakar)
  * `src/main/java/com/meridian/auditor/dto/EmployeeMonthlySummary.java`
* **All Entities & Enums (`src/main/java/com/meridian/auditor/entity/*`):**
  * `ExpenseClaim.java`, `ExpenseLineItem.java`, `ReceiptFile.java`, `PolicySettings.java`, `DynamicRule.java`
  * `AuditOutcome.java`, `ClaimStatus.java`, `CityTier.java`, `ExpenseCategory.java`
* **Repository interfaces (`src/main/java/com/meridian/auditor/repository/*`)**

---

## 4. Honest Status: What Is Mocked, Hardcoded, or Untested

Be upfront about these before demo day:

1. **Demo Data Is Scoped to `SampleDataService` ("Load 12-Receipt Demo Pack"):**
   * Normal receipt uploads via `GeminiReceiptExtractor` never use hardcoded or sample values. Sample extractions exist only inside `SampleDataService.loadDemoClaims()`, and loaded demo claims are labelled `Demo Data` on screen.
   * When `GEMINI_API_KEY` is blank on a normal upload, text PDFs use basic regex (`parsePlainTextReceipt`) and images return unreadable fields (`Needs info`) with an `"offline mode"` warning.
2. **Live Gemini API Is Untested So Far:**
   * All current tests (`AuditorIntegrationTest` and `PolicyAuditEngineTest`) ran with `gemini.api.key=` (empty). Real Gemini responses on messy phone photos, Hindi/Telugu scripts, and multi-page PDFs still need live testing by Member 2.
3. **Sample Receipts Are Synthetic:**
   * `SampleDataService` generates clean PNG/PDF graphics via Java2D and PDFBox with English labels rather than real camera photos or native Hindi/Telugu fonts.
4. **Test Coverage Is Light Outside the Policy Engine:**
   * Currently there are **7 tests total**: 6 unit tests in `PolicyAuditEngineTest` and 1 end-to-end integration test in `AuditorIntegrationTest`.
   * There are **no unit tests yet** for `GeminiReceiptExtractor`, `CsvReportService`, `PdfReportService`, `PolicyService`, or `ClaimController` error handling.
5. **Re-Audit Runs Globally Across All DB Rows:**
   * `PolicyAuditEngine.auditAllClaims()` loads all claims in the database on every edit/rule change. This is fast and ensures month-wide duplicate & daily-cap accuracy for a 200-person demo, though for thousands of claims later it should be scoped by `claimMonth`.
6. **No Login / Auth / Payment / ERP:**
   * Intentionally omitted per Track 3 ("Not needed: login, actual payment, ERP integration, tax filing").

---

## 5. Git Workflow for the Team

> **Important:** Wait until the base code + `TEAM.md` are pushed to `main` on GitHub before creating the 4 feature branches.

### Step 1: Clone the Repo (Everyone except repo owner if already cloned)
```bash
git clone https://github.com/nagaratnakarmandadi/SuperIntelliMachines.git
cd SuperIntelliMachines
```

### Step 2: Create Your Feature Branch from `main`
```bash
git checkout main
git pull origin main

# Pick ONLY your own branch:
git checkout -b feature/backend-api      # Nagaratnakar
# OR
git checkout -b feature/ai-extraction    # Member 2
# OR
git checkout -b feature/policy-engine    # Member 3
# OR
git checkout -b feature/ui               # Member 4
```

### Step 3: Pull `main` Daily to Avoid Merge Conflicts
```bash
git checkout main
git pull origin main
git checkout <your-branch>
git merge main
```

### Step 4: Test Locally Before Every Commit
Never commit `.env`, `data/`, `uploads/`, or any API keys!
```bash
./mvnw test        # Mac/Linux
.\mvnw.cmd test    # Windows PowerShell
```
Stage and commit only your changed source/test/template files:
```bash
git status
git add <your-files>
git commit -m "feat(policy): describe what you changed"
git push -u origin <your-branch>
```

### Step 5: Open a Pull Request & Get 1 Review
1. On GitHub (`nagaratnakarmandadi/SuperIntelliMachines`), click **Compare & pull request** from your branch into `main`.
2. Summarize what you changed, which tests passed (`./mvnw test`), and whether any shared files were touched.
3. Ask **at least one teammate** to review and approve the PR before merging into `main`.
