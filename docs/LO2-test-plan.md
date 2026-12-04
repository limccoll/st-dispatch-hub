# LO2 – Test plan

This is my plan for testing the three requirements I chose in `LO1-requirements.md`: **R1** charge calculation, **R9** concurrent duplicate manifests and **R7** response time. I followed the layout of the course's sample test-planning document: priority, then scaffolding and instrumentation, then process and risk, then evaluation.

## 1. Priority and prerequisites

I ranked them by how likely a fault is × how bad it would be if it happened.

| Priority | Req | Likelihood | Impact | Prerequisites (must exist before testing) |
|---|---|---|---|---|
| 1 | **R9** duplicates | **High**: check-then-act with the S3 write and every tariff call in between; suspected in my CW3 report | **High**: double billing, silent, found late | Whole registration path; a shared stateful store; parallel threads; a stub with a settable delay |
| 2 | **R1** charge | **Low**: BigDecimal, 5 ILP tests, spec example passes | **High**: wrong money on every parcel | Only `ChargeCalculator` + the spec's worked example, so it can be tested from day one |
| 3 | **R7** response time | **Medium**: one sequential tariff call per parcel, no parcel limit | **Medium**: delay, but it can trigger R9 via retries | Whole system; the same settable-delay stub; a timing collector; a **baseline measurement** before the target can be set |

R1 comes below R9 even though it's about money. That's because it's *unlikely* to be broken, not because it doesn't matter. Following P&Y ch3, my top-priority requirement gets **two different approaches**: for R9, that's the concurrency test **and** a code review of the check-then-act (the review is in LO5).

## 2. Scaffolding and instrumentation

**Scaffolding** is code that only exists so I can test. **Instrumentation** is code that records what happened.

**What I already had from ILP:**
| Item | Kind | Used for |
|---|---|---|
| `inmemory` profile (`InMemoryShipmentRepository`, `InMemoryManifestArchive`) | Scaffolding: stateful fake store | R1 system test, R7, R9 |
| `SimulationTariffClient` | Scaffolding: fixed prices, instant answers | R1 system test (known prices → known expected total) |
| Self-served fake tariff endpoint (`RestTariffClientTest`) | Scaffolding: real HTTP stub, fixed 1.5 s slow mode | Basis for the settable-delay stub |
| Mockito mocks | Scaffolding: scripted fakes | Existing fault-injection tests (R4/R5); **not** R9 |
| Logs with `shipmentRef` / `manifestNo` | Instrumentation | Tracing each request; with the fix out, one "Registered shipment" line per duplicate shows they all got past the check |
| JaCoCo | Instrumentation | Line/branch coverage (LO3/LO4) |
| Spring Boot Actuator | Instrumentation (not yet used) | Built-in per-request timer; could give production percentiles |

**What each requirement needs:**
| Req | Scaffolding | Why this choice | Instrumentation |
|---|---|---|---|
| R1 | Unit: none. System: `inmemory` + `SimulationTariffClient` | Fixed simulation prices give an exact expected total | Expected vs actual charge |
| R9 | `inmemory` + **settable-delay stub** + **concurrent-request helper** (threads + `CountDownLatch`) | A mock replays scripted answers and **has no state**, so it cannot show a race. The in-memory store remembers writes, so A's save is visible to B. The delay widens the check→write gap | Count of 201/409 per run, stored shipments, failure rate over ~100 runs |
| R7 | `inmemory` + **settable-delay stub** (real HTTP) | The simulation client answers instantly and never times out, so only a real HTTP stub can exercise the 2 s timeouts | Response time per request → median, p95; warm-up runs discarded |

**What I had to build first (R7 and R9 both use it):** the settable-delay tariff stub, the concurrent-request helper and a timing collector.

## 3. Process and lifecycle (P&Y ch20)

I mixed two lifecycles on purpose:
- **V-model for the system I already had.** CW2 was built from the spec and tested afterwards. Each requirement sits at a level of the V: R1 → unit (code and design), R9 → integration and system, R7 → system (the requirement itself). The weakness is that testing late finds faults late, and that's how R9 got past ILP.
- **TDD for R9.** I wrote the concurrency test first. It should fail (**red**), which proves the bug is real. Then I added the fix until it passed (**green**): in the in-memory store, `put` is `synchronized` and refuses a second shipment with the same `manifestNo`, so the check and the save happen as one locked step. Then I tidied up. The DynamoDB version of the fix (a guard record keyed on `manifestNo`, written with a conditional put in the same transaction) is designed but not built; see LO4. The test stays in as a **regression test**. Strictly speaking, this is test-first bug fixing on code that already existed, but it follows the TDD cycle the course teaches.
- **R7 is measure first:** get a baseline, then set the target, then do the timing runs. It's a late system test, so it's V-model.

**Schedule:**
| # | Task | Depends on | When |
|---|---|---|---|
| 1 | Build settable-delay stub + concurrent-request helper | – | Wed AM |
| 2 | R9: red test → fix → green; failure rate over 100 runs | 1 | Wed AM |
| 3 | R1: new boundary tests (unit + system) | – | Wed (any time) |
| 4 | R7: baseline → target → timing runs | 1 | Wed PM |
| 5 | Coverage (JaCoCo) + mutation (PIT) runs | 2–4 | Wed PM |

## 4. Evaluation of the plan (2.2)

| Weak spot | Consequence | Mitigation / status |
|---|---|---|
| **R9: passing ≠ proven.** Races are non-deterministic | 100 clean runs make the bug unlikely, not impossible | Slow stub widens the window; report the failure rate, not "pass"; second approach: code review |
| **R9: in-memory ≠ DynamoDB.** The real check reads an eventually consistent GSI | Test **underestimates** the problem; non-simultaneous requests could also slip through on AWS | Not covered (no LocalStack/AWS test, time); gap for LO4 |
| **R7: I choose the stub delay and the target** | Could pass while the real system is too slow; laptop timings are optimistic | Range of delays (fast/slow/hanging); median + p95; target stated as my own |
| **R1: oracle problem** | A misread formula makes code and test agree and both be wrong | Hand-worked boundary cases; spec example as a system test |
| **Deliberately not planned:** concurrent load from many carriers, crash between the S3 and DynamoDB writes, real AWS, security | Untested risks | Listed as gaps in LO4 |
| **Schedule:** all implementation on one day | Overrun squeezes R7 | Priority order protects R9 and R1; R7 cut to 1 parcel count × 2 delays if needed. **This happened:** R7 ran with 10 parcels, healthy and slow tariff only |

## 5. Evaluation of the instrumentation (2.4)

- **Mocks** are good for forcing failures (fault injection), but they only check what I scripted, so they're no use for races or timing.
- **The settable-delay stub** gives real HTTP behaviour (real timeouts, 404s and 500s), but not the real service's data or speed.
- **The simulation tariff client** is fine for R1's expected prices, but it can't test R7 or timeouts.
- **Timing with a stopwatch inside the tests** includes some test overhead, and the JVM is slow on the first runs, so I throw the warm-up runs away.
- **Logs** trace each request and would work in production too, but nothing **raises an alert** on a duplicate. A better version would be a metric that counts registrations per `manifestNo`.
- **JaCoCo** shows that code ran, not that the results were checked. So I added mutation testing (LO4).
- **The main things I'd improve:** LocalStack in CI, to get real S3 and DynamoDB behaviour, and Actuator percentiles in production, so I could swap my guessed stub delays for real timing data.
