# Meridian Expense Claim Auditor

AI-assisted receipt extraction paired with a deterministic, editable policy audit engine for finance review.

## Key Features
- **Multimodal Receipt Extraction with Spring AI (Photos & PDFs):** Uses **Spring AI** (`ChatClient` + `OpenAiChatModel`) pointed at **Groq** (`qwen/qwen3.8-27b` via `GROQ_API_KEY`, converting PDFs to PNG/text via PDFBox), with **Gemini** (`gemini-3.8-flash` via `GEMINI_API_KEY`) as secondary provider, to read English, Hindi, Telugu, and mixed-language receipts + employee notes, split mixed bills, extract GST breakdowns, and capture both figures and words. While AI only reads the receipt, Java (`PolicyAuditEngine`) makes every policy decision.
- **Zero-Guessing Policy:** Blurry or unreadable dates/amounts are left blank and flagged as `Needs info` for finance review instead of guessing.
- **Deterministic Policy Engine (P1–P12):** Pure Java evaluates submission window (30 days), no-receipt caps (`<= ₹200`, `₹1,000/mo`), city-tier hotel & daily meal caps, breakfast-overlap detection, client meal per-head caps, travel class & flight approval checks, laundry trip-length rules, alcohol/personal exclusions, and `> ₹25,000/mo` Finance Head escalation.
- **Month-Wide Memory:** Detects duplicate uploads (SHA-256 image hash, bill number, or vendor+date+amount) and sums daily meals/local travel/laundry across all claims on the same date.
- **Editable Policy & Dynamic Rule Builder:** Change any limit or add brand-new custom rules in `/policy` and re-audit all claims instantly without touching code.
- **12-Receipt Starter Pack & Reports:** Includes generated PNG/PDF receipts covering every edge case, 1-tap Approve/Reject/Request Info, and CSV/PDF month-end exports.

## Running Locally

By default, the app runs with a file-backed **H2** database (`./data/auditor-db`) so no database server setup is needed.

```bash
# Optional: set your Gemini key for live OCR & multilingual translation
# Without it, the app runs in offline mode (prompts manual entry for unreadable fields)
export GEMINI_API_KEY=your_key_here

./mvnw spring-boot:run
```
On Windows PowerShell:
```powershell
# Use Groq (recommended if you have a Groq key)
$env:GROQ_API_KEY="your_groq_key_here"
$env:GROQ_MODEL="qwen/qwen3.8-27b"
# OR use Gemini:
# $env:GEMINI_API_KEY="your_gemini_key_here"
.\mvnw.cmd spring-boot:run
```

### Optional: Run with MySQL Instead of H2
Ensure MySQL 8 is running on `localhost:3306`, then activate the `mysql` profile:
```powershell
$env:SPRING_PROFILES_ACTIVE="mysql"
$env:DB_USERNAME="root"
$env:DB_PASSWORD="your_mysql_password"
.\mvnw.cmd spring-boot:run
```
Open `http://localhost:8080`. Click **Load 12-Receipt Demo Pack** on the Review Queue or upload files from `sample-receipts/`.

## Running Tests
```bash
./mvnw test
```
