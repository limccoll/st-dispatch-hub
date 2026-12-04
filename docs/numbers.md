# Numbers – every figure behind the portfolio

This is every measurement in one place. The explanations are in the LO documents, so this file is just the figures and where each one came from. I ran all the commands from `dispatch-hub/`. Latest full run: 4 Dec 2026 (167 runs, 0 failures, coverage gate met).

---

## 1. Test suite

| | Count |
|---|---|
| Test methods | **68** (58 from ILP + 1 R9 + 7 R1 + 2 R7) |
| Test executions per full run | **167** (R9 repeats 100 times) |
| Failures | **0** |
| Full run time | ~1.5 min (R7 ~62 s, R9 ~13 s) |

Source: `./mvnw verify`. The per-class reports go to `target/surefire-reports/`, which isn't in the repo, so rerun it to get them.

| Test class | Tests | Level | New for ST? |
|---|---|---|---|
| `ChargeCalculatorTest` | 9 | Unit | 4 of them (R1) |
| `SimulationTariffClientTest` | 3 | Unit | 1 of them (R1) |
| `ManifestMapperTest` | 5 | Unit | – |
| `ShipmentRegistrationServiceTest` | 8 | Unit (mocks, fault injection) | – |
| `S3ManifestArchiveTest` | 4 | Unit (mocked AWS) | – |
| `DynamoShipmentRepositoryTest` | 9 | Unit (mocked AWS) | – |
| `RestTariffClientTest` | 6 | Integration (real local HTTP) | – |
| `TariffClientSelectionTest` | 4 | Integration (Spring wiring) | – |
| `ShipmentControllerTest` | 6 | Integration (web layer) | – |
| `ShipmentApiIntegrationTest` | 11 | System (whole app, in-memory stores) | 2 of them (R1) |
| `R9ConcurrencyTest` | 1 (×100) | System | yes (R9) |
| `R7TimingTest` | 2 | System | yes (R7) |

---

## 2. Coverage (JaCoCo)

| | Start (ILP tests) | Now | Target |
|---|---|---|---|
| Line coverage | 93.7% | **93.7%** (372/397) | ≥ 90% |
| Branch coverage | 87.0% | **87.5%** (49/56) | ≥ 85% |

By package (now):

| Package | Lines | Branches |
|---|---|---|
| `service` | 95.5% (105/110) | 86.4% (19/22) |
| `client` | 100% (37/37) | 78.6% (11/14) |
| `repository` | 100% (106/106) | 87.5% (7/8) |
| `controller` | 95.1% (39/41) | 100% (8/8) |
| `mapper` | 100% (47/47) | 100% (2/2) |
| `config` | 42.9% (12/28) | – (AWS client setup never runs in tests) |

Source: `reports/jacoco/index.html` (copy of `target/site/jacoco/` from the 4 Dec run). The build fails below the targets (`./mvnw verify`, JaCoCo check). Screenshots: `screenshots/all-tests-pass.png` (167 runs pass, gate met), `screenshots/jacoco-coverage.png` (the report) and `screenshots/coverage-gate.png` (the gate passing, then failing at 95%).

---

## 3. Mutation testing (PIT)

| | Start (ILP tests) | Now, default mutators | Now, all mutators |
|---|---|---|---|
| Mutants | 91 | 92 | 691 |
| Killed | 87 | 89 | 594 |
| Score | 95.6% | **96.7%** | **86.0%** |
| Mutants in `ChargeCalculator` (the money code) | 1 | **1** (1 killed) | **23** (23 killed) |

In the default run, these are the 3 that weren't killed:
| Where | Result | Meaning |
|---|---|---|
| `ManifestReader:77` | survived | no test checks the error message text |
| `ProblemReportAdvice:100` | no coverage | wrong-content-type handler never run |
| `ShipmentQueryService:66` | no coverage | "DB row exists but file missing" never run |

The mutant that survived at `SimulationTariffClient:37` (the tariff range check) at the start is now killed by `catalogEdgesExist` (R1).

All mutators, classes with the most mutants left alive: `ManifestReader` 38/61, `ProblemReportAdvice` 54/70, `ShipmentRegistrationService` 80/93.

Source: `reports/pit/` (default) and `reports/pit-all/` (`-Dmutators=ALL`), copies of `target/pit-reports*/`, rerun on 4 Dec on the final tests (same figures as 3 Dec). Screenshots: `screenshots/pit-default.png` and `screenshots/pit-all-service.png`.

---

## 4. R9 – same manifest sent five times at once

Setup: the whole app with in-memory stores, 5 threads released together, 10 parcels, and the stub tariff waiting 5 ms per call.

| Run | Statuses returned | Accepted | Stored | Result |
|---|---|---|---|---|
| Before fix | 201, 201, 201, 201, 201 | 5 | not checked (test stopped at the first assertion) | **fail** (bug confirmed) |
| After fix | 409, 409, 201, 409, 409 | 1 | 1 | pass |

100 repetitions each:

| Fix | Delay | Parcels | Runs failed | Accepted per run |
|---|---|---|---|---|
| in | 5 ms | 10 | **0 / 100** | 1 every time |
| out | 5 ms | 10 | **100 / 100** | 5 every time |
| out | 0 ms | 10 | 100 / 100 | 5 every time |
| out | 0 ms | 1 | 100 / 100 | 5 in 95 runs, 4 in 3, 3 in 2 |

Screenshots: `screenshots/r9-red-no-fix.png` (fix out: expected 1 accepted, was 5) and `screenshots/r9-green-with-fix.png` (fix in: 100/100 pass).

Statistics (the rule of three: 0 failures in n runs lets me be 95% sure the failure rate is below about 3/n):

| Clean runs | Rules out failure rates above |
|---|---|
| 100 (what I ran) | ~3% |
| 3,000 | ~0.1% |
| 30,000 | ~0.01% |

---

## 5. R1 – charge formula, boundary tests

| Test | Level | Input | Expected | Result |
|---|---|---|---|---|
| `justBelowHalfRoundsDown` | Unit | 1.00499 | 1.00 | pass |
| `smallestWeightIsPriced` | Unit | 0.004 kg, TRF-1 | 4.96 (4.95 would mean weight ignored or rounded early) | pass |
| `largeValuesStayExact` | Unit | 10,000 kg, TRF-1 | 13204.95 | pass |
| `negativeSurchargeIsNotRejected` | Unit | surcharge −1.50 | −5.00 | pass (**requirements gap**) |
| `catalogEdgesExist` | Unit | TRF-1, TRF-500 | both exist | pass |
| `allUnratedTotalIsZero` | System | no priced parcels | 0.00 | pass |
| `smallestWeightIsPricedEndToEnd` | System | 0.004 kg via POST | 201, 4.96 | pass |

Already covered by my ILP tests: 1.005 → 1.01, rounding once at the end, both spec examples, 16.99 end to end, weight 0 / −1 → 400, TRF-0 / TRF-501 unknown.

---

## 6. R7 – response time, 10-parcel POST

The first 10 runs are thrown away as warm-up, then 100 runs are timed, and every run must return 201.

| Run (3 Dec) | Healthy tariff (0 ms): median / p95 | Slow tariff (50 ms per call): median / p95 |
|---|---|---|
| Baseline 1 | 4 / 7 ms | 579 / 597 ms |
| Baseline 2 | 4 / 7 ms | 581 / 597 ms |
| Baseline 3 | 4 / 8 ms | 580 / 601 ms |
| Full suite (after target set) | 4 / 7 ms | 585 / 605 ms |
| Full suite (terminal) | 2 / 4 ms | 557 / 572 ms |
| Full suite (IntelliJ) | 1 / 2 ms | 551 / 565 ms |
| Full suite (4 Dec, final) | 2 / 10 ms | 555 / 568 ms |

| | Value |
|---|---|
| Target (my choice, spec gives none) | p95 ≤ 50 ms, healthy tariff |
| Achieved | p95 2–10 ms across 7 runs → **met** |
| Slow case floor | 10 parcels × 50 ms = 500 ms; median always above it |
| Hanging case (not run) | ≈ 2 s timeout × 10 parcels ≈ 20 s per request |

---

## 7. Targets vs achieved

| What | Target | Achieved | Met? |
|---|---|---|---|
| R1 boundaries | all identified, on + off | all 7 new + ILP | yes |
| R1 money-code mutants | 100% | 23/23 | yes |
| Line coverage | ≥ 90% | 93.7% | yes |
| Branch coverage | ≥ 85% | 87.5% | yes |
| Mutation score (default) | ≥ 90% | 96.7% | yes |
| R9, in-memory | 0 duplicates in 100 bursts | 0/100 | yes |
| R9, DynamoDB | same | not fixed, not tested | **no** |
| R7 | p95 ≤ 50 ms | 2–10 ms (laptop only) | yes |

---

## 8. Review and CI (LO5)

| | Figure |
|---|---|
| Classes reviewed | 2 (`ShipmentRegistrationService`, `RestTariffClient`) |
| Checklist items | 9 (5 from the lecture + 4 of my own) |
| Issues found | 8 |
| …that no ordinary test would catch | 3 |
| ERROR log lines from simultaneous duplicates, 100 R9 runs | 400 |
| Leftover template TODO comments | 26, in 7 main-code files |
| Coverage gate raised to 95% branch | build **fails**: "branches covered ratio is 0.87, but expected minimum is 0.95" |
| HALF_UP swapped for HALF_EVEN | 1 of 9 `ChargeCalculatorTest` tests fails (`roundsHalfUpNotHalfEven`) |
| R9 fix removed | 100 of 100 runs fail |
