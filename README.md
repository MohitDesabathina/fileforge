# FileForge

A Spring Batch job divides a generated file into two ranges. PostgreSQL commits each chunk’s line outcomes and progress together so a restarted worker can resume without counting a line twice.

[Implementation](src/main/java/forge/Forge.java) · [Tests](src/test/java/forge/GuardTest.java) · [Architecture](ARCHITECTURE.md) · [Benchmark](BENCHMARK.md) · [CI runs](https://github.com/MohitDesabathina/fileforge/actions/workflows/ci.yml)

[Regression test](https://github.com/MohitDesabathina/fileforge/blob/794d5a8d7d4cc9173ed38be04956c99d536e16f5/src/test/java/forge/GuardTest.java#L22) · Inspect how restart handles a changed input row before trusting the saved cursor.

> **Project history.** Published on GitHub in December 2026. The commit history includes reconstructed milestones. [Development notes](STATUS.md) explain the dates and the scope of the tests.

Synthetic data for a trusted local workstation. Keep the database and API private. No user authentication.

## Local workflow
Use Temurin 21.0.13.1+2 via JAVA_HOME or .runtime/jdk. On Windows run setup.bat, verify.bat fast, verify.bat full, then run.bat. Open the loopback port printed by Tomcat. Stop with Ctrl+C. The first setup fetches Maven 3.9.11 and locked dependencies from Maven Central. Supply offline to setup with the verified .runtime/m.zip and .runtime/repo caches. The Maven wrapper always works offline. For a failed checksum, preserve the suspect cache and build from a fresh copy.
On macOS use sh setup.sh, sh verify.sh fast, sh verify.sh full and sh run.sh. macOS not runtime-verified. Native platform coverage depends on the locked database binaries. Windows Lite is the target platform. Docker support is unverified.

The embedded server uses .runtime/data. Back up the directory after shutdown. Preserve the original if startup fails. Check for another instance and restore a known good copy separately. Never force a lock open. Test databases are separate. Reproduce Windows packaging with pwsh -NoProfile -File release.ps1 from a Git working tree with JAVA_HOME set, Git, Edge and PowerShell 7 available. The source archives omit runtime and private logs.

Choose CSV, FIXED or JSONL, a count from 2 to 50,000 and a delay of 0 to 86,400 seconds. Schedule an import. Inspect the reconciliation card for accepted and quarantined counts, total minor units and invalid lines. Every seventeenth generated line has a zero amount. The input contract uses ASCII account identifiers A plus six digits and positive amounts of at most eight digits. CSV is headerless with two unquoted fields. FIXED uses seven account characters and eight digits. JSONL uses code and integer amount. Arbitrary uploads are disabled.

POST /api/jobs with X-Lab set to local and JSON such as {"format":"CSV","rows":510,"delay":5}. GET /api/state returns the 40 latest jobs by due time. GET /api/quarantine/{id} lists rejected records. POST /api/retry/{id} with the same header retries a failed job. Restore the original generated file from backup before retry if damaged. Back up .runtime/inbox alongside the stopped database. The scheduler checks once per second between jobs, processing overdue or interrupted imports on startup.
Optional Docker PostgreSQL uses FORGE_PG_PASSWORD and docker compose up -d. Set FORGE_PG_PORT to the host port from docker compose port postgres 5432 before launching. Use one instance per database. Image version tag only. The full test suite uses embedded PostgreSQL.

## Quarantine review and corrections
Open Inspect for a completed job and search quarantine by source text or reason. Correct once using an A followed by six digits and 1–99,999,999 minor units. Job and source totals remain intact. The adjusted view includes each repair once. GET /api/triage/{job} accepts reason, q, unresolved, offset and limit. POST /api/corrections with X-Lab local takes requestId and job UUIDs, line, code and amount. Reuse requestId only for identical retries. CSV covers the current page.
