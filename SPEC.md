# FileForge
1. Generate synthetic CSV, JSON Lines and fixed-width files. Validate identifiers and minor units. Quarantine malformed records with source line numbers and reasons.
2. Schedule delayed jobs and partition a file across workers. Use real Spring Batch steps with transactional restart checkpoints in PostgreSQL. Reconcile counts and totals.
3. Kill a worker JVM at a known mid-job boundary, then launch another to complete without duplicating writes. Reject corrupted input.
4. Expose a local API and accessible console. Verify persistence, throughput, setup, negative cache cases and deterministic release.
