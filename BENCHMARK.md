# Two-partition import

The [CI workflow](.github/workflows/ci.yml) measures the following operation on a shared GitHub runner.

**Import a 100-row batch before transaction commit** · 200 samples from `target/hot.csv`.

Open a successful [workflow run](https://github.com/MohitDesabathina/fileforge/actions/workflows/ci.yml) to see p50, p95 and p99 in milliseconds. The summary sorts nanoseconds and takes one-based rank `ceil(n × p / 100)`. The measurement step also prints the numeric samples in its log. Timing varies with runner load. The check validates the sample count and format, without a latency threshold.

## Historical workstation results

The original raw files are unavailable in this checkout. The figures below describe a separate run and cannot be verified from the new CI timings.

Windows x64, Core i5-12500T, Temurin 21.0.13.1+2. ForgeTest.load reads 20,000 synthetic JSONL rows in two equal ranges and writes 100 outcomes per tasklet transaction to embedded PostgreSQL 14.25. Samples measure cursor lock, parsing, batch insert and cursor update, excluding transaction commit. Entire run including file read, hash, commits and reconciliation took 1.2567854 seconds, excluding file generation.

New runs write samples to `target/hot.csv` (elapsed nanoseconds). Sorted nearest ranks for 200 samples give p50 7.3483 ms, p95 16.2416 ms and p99 36.6751 ms. Single shared workstation run, local services only.

The load test records all 200 intervals without a separate warm-up. It also writes total run time in nanoseconds to `target/wall.txt`.

## Reproduce locally

After setup, run `verify.bat full` in the project root on Windows. The CSV is generated locally. The original run’s `evidence/hot.csv` is absent from this checkout, so the reported figures are historical and cannot be recomputed from the repository alone. To check a new run, sort the nanoseconds, select one-based ranks `ceil(n × p / 100)` for p = 50, 95 and 99, and divide by 1,000,000 for milliseconds.
