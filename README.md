# Software Testing portfolio – Dispatch Manifest Hub (Liam McColl)

This repo is the code and evidence behind my Software Testing (INFR10057, 2026/27) portfolio.
The system under test is my ILP CW2 Dispatch Manifest Hub (Spring Boot 3.4, Java 21, S3 +
DynamoDB, an external tariff service). The 3-page portfolio is the short version, and the detail is here.

The three requirements I carry through every LO:
- **R1** – each parcel charge is right to the penny (rounded half-up, once, at the end)
- **R9** – the same manifest sent several times at once → only one accepted (201), the rest 409
- **R7** – a 10-parcel POST answers quickly (p95 ≤ 50 ms with a healthy tariff service)

## Where things are

| LO | Document | What is in it |
|---|---|---|
| 1 | `docs/LO1-requirements.md` | requirements (R1, R3–R9), their level and test approach, boundary table for R1 |
| 2 | `docs/LO2-test-plan.md` | priorities, scaffolding and instrumentation, lifecycle (V-model + TDD for R9), risks |
| 3 | `docs/LO3-test-results.md` | test log: R9 red → fix → green, R1 boundary tests, R7 timing runs |
| 3 | `docs/LO3-tooling-guide.md` | the test helpers (fake tariff service, starting gun, stopwatch) and the commands I use |
| 4 | `docs/LO4-evaluation.md` | gaps, targets vs achieved, mutation testing, what 100 clean R9 runs do and do not show |
| 5 | `docs/LO5-review-and-ci.md` | code review against a checklist, CI pipeline design |
| – | `docs/numbers.md` | every figure in the portfolio and where it came from |
| – | `docs/screenshots/` | IntelliJ runs, coverage, mutation reports, R9 red/green |
| – | `docs/reports/` | copies of the JaCoCo coverage and mutation testing (PIT) HTML reports (`target/` is not in the repo) |

## The tests I added for Software Testing

The 58 ILP tests are still here, and I added 10 new test methods. The full table is in `docs/numbers.md` §1.

| Where | What |
|---|---|
| `src/test/.../service/ChargeCalculatorTest` | R1 boundary values (just below the half, tiny and huge weight, negative surcharge) |
| `src/test/.../client/SimulationTariffClientTest` | R1: first and last tariff codes exist (`catalogEdgesExist`) |
| `src/test/.../controller/ShipmentApiIntegrationTest` | R1 end to end: all-unrated total, tiny weight through a real POST |
| `src/test/.../controller/R9ConcurrencyTest` | R9: 5 identical POSTs at once, repeated 100 times; exactly one 201 and four 409s |
| `src/test/.../controller/R7TimingTest` | R7: 10 warm-up + 100 timed POSTs, median and p95, healthy and slow tariff |
| `src/test/.../support/` | scaffolding: `StubTariffController` (fake tariff service with a settable delay), `StubTariffSetup` (starts the app with in-memory stores), `Concurrently` (starting gun for threads), `TimingStats` (median / p95) |

The R9 fix is in `src/main/.../repository/InMemoryShipmentRepository.java` (`put` is
`synchronized` and refuses a second shipment with the same manifest number). The DynamoDB
version is not fixed; see `docs/LO4-evaluation.md`.

## How to run it

```bash
./mvnw verify                                                   # all 167 test runs + JaCoCo report + coverage gate (90% line / 85% branch)
./mvnw test-compile org.pitest:pitest-maven:mutationCoverage    # mutation testing, report in target/pit-reports/
./mvnw test -Dtest=R9ConcurrencyTest                            # R9 only (~13 s)
./mvnw test -Dtest=R7TimingTest                                 # R7 only (~1 min), prints median and p95
```

IntelliJ run configs are in `.run/` (1 all tests + gate, 2 gate at my targets, 3 gate at 95%
branch which should fail, 4 test tree, 5 R9 ×100, 6 R1 boundaries).

The CI pipeline design is `.gitlab-ci.yml` (build → test → slow checks → system). It has not run
on a GitLab runner; the build, test, performance and mutation commands have been run locally.

## Where the code came from

The app itself is my ILP Coursework 2 submission. I left out the original template README,
because it is about building and submitting for ILP, not about testing. `dry_run.sh` and
`check_submission.sh` are the ILP checking scripts, and the system stage of the CI design reuses `dry_run.sh`.
