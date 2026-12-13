# AI usage log

Required deliverable: what was asked, what was kept, and above all what was corrected, and why.

| Date | Who | Tool | What was asked | Kept | Corrected / rejected — why |
|---|---|---|---|---|---|
| 2026-12-11 | PM | Claude | Repository structure and scaffold for the 4 repos | Structure, CI skeletons, compose files | CODEOWNERS does not require each team's approval — added the required-approvals rule instead |
| 2026-12-13 | MH | Claude | CFL-31: PAN masking, log masking, transactionId MDC filter, error format in cartati-common | `PanMasking`, `SensitiveDataMasker`, masking Logback encoder + shipped `console-appender.xml`, `TransactionMdc` / `TransactionIdMdcFilter`, `Problem` / `ErrorCode`, tests with a real Logback | Contract `MaskedPan` needs ≥ 6 stars but allows 13-digit PANs → always 6 stars minimum. Digit runs glued to letters or inside a UUID are not masked, otherwise traceIds / transactionIds were corrupted in logs. Header `X-Transaction-Id` only accepted if it is a UUID (log forging). Logback/SLF4J/Servlet kept `provided` to respect “no runtime dependency” |
| 2026-12-13 | MH | Claude | CFL-38: Flyway V2 of users_db (user-service) and recon_db (reconciliation-service, cartati-team-c) from CARTATI_database_v2.pdf | V2 scripts, Testcontainers tests of the constraints, user-service moved from ddl-auto update + H2 to Flyway + validate + PostgreSQL in tests | The PDF requires UNIQUE email but the service did not check it → added a duplicate check (case-insensitive) and blank email stored as NULL, otherwise a 500. recon record_type uses the clearing vocabulary (CAPTURE / REFUND) on both sides so (operation_id, record_type) can match. In @Transactional tests, one expected SQL failure per test (PostgreSQL aborts the transaction after an error) |
