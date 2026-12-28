# Implementation plan

1. Bootstrap a reproducible multi-module Android Studio build with a JVM-only engine.
2. Acquire timestamped device events and GNSS fixes with optional providers and explicit gaps.
3. Implement motion projection, robust pressure processing, vertical state estimation and quality reporting.
4. Use stable endpoint windows for point, floor, precision and terrain work. Use continuous estimates for tracks.
5. Separate absolute calibration from the session zero. Keep a trace of every applied correction.
6. Use an application-scoped recorder shared by a lifecycle-aware ViewModel and a foreground tracking service.
7. Persist local history, raw event batches, settings and calibration records. Stream exports to a shareable cache file.
8. Provide Compose screens for field work, trace inspection, calibration, diagnostics and history.
9. Exercise the algorithms with deterministic simulations, build both APKs, check instrumentation where possible and document field validation.
