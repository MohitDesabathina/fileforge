> **Historical development log.** Checkpoints, pending tasks and artifact paths refer to the local builds described below. Files mentioned here may be absent from this checkout. See the [README](README.md) for usage instructions and notes on reconstructed dates.

# IMPLEMENTING | New app. Approval row inspected. Next verify core workflow.
Spring Batch 6.1.1 bootstrap package -DskipTests exit 0 10.310s evidence/bootstrap.log. Added tasklets, API and validators. Next compile and exercise failure recovery.
Maven package -DskipTests exit 0 5.922s. Maven -B -ntp -Dfull=true verify 6 passed exit 0 32.089s evidence/full.log. Worker halt exit 74 mid-write and resume exit 0. Reconciled 1000 distinct lines. OSV 164 JARs 3 flags. Next clean setup and launcher checks.
setup.bat online isolated .runtime/online-8c428/online.log exit 0 34.877s 506 checksums. probe.ps1 -Capture target exit 0 17.380s and 12.262s with 1440 accepted and 90 rejected across restart. cache-test.ps1 rejected missing and modified artifacts. setup.bat offline exit 0. Both themes visually inspected. node ../../.tools-reverse/keyboard29.cjs exit 0 evidence/key.log. Next clean release.
 
## VERIFYING | independent audit pending
Fast 5 passed, full 6 passed. Child interrupted and restarted in clean path. Both native launches returned 3 complete imports, 1440 accepted and 90 rejected. ZIP entries verified.
Windows Lite via pwsh -NoProfile -File release.ps1 in .release/4c06a8b/Test é. Live STATUS updated after packaging. See FAANG-REVIEW-DRAFT.md for limitations.
setup .\setup.bat offline exit=0 seconds=15.6325577
fast .\verify.bat fast exit=0 seconds=26.6308037
full .\verify.bat full exit=0 seconds=21.6656984
launcher powershell -NoProfile -ExecutionPolicy Bypass -File probe.ps1 -Capture target exit=0 seconds=26.7978977
Both ZIPs SHA-256 4E3F993ECE8493A6319E66FD8ECCC029EA51B13141FA14CFE29C0170BD8FC7BE
Unchanged source manifest SHA-256 A259FF6E67C5D4148B4EC48290DFABD5AB05464B94A7EE25D1A3A4CB44B7D21C
The original ZIPs and TRANSFER.sha256 predate these changes.
