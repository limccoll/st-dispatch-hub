# LO1 – Requirements and testing strategy

**System under test:** the CampusShop Dispatch Manifest Hub, which I built for ILP Coursework 2. Carriers POST a dispatch manifest (a list of the parcels going out that night). The service then (1) rejects a duplicate `manifestNo` with a 409, (2) archives the raw JSON in S3, (3) prices each parcel through an external tariff service, one call per parcel, and (4) indexes the shipment in DynamoDB. GET and DELETE read and remove shipments.

**Selection.** I picked three requirements that differ in type, level and risk, and I carry them through the whole portfolio (LO2–LO4). The others are listed at the end, with the ILP tests that already cover them.

| ID | Requirement | Type | Level | Approach |
|---|---|---|---|---|
| R1 | Parcel charge = (baseFee + pricePerKg × weightKg) × (1 + fuelSurchargeRate), rounded half-up to 2 dp once at the end; total = sum of RATED charges only | Functional (correctness) | Unit → System | Boundary value analysis |
| R9 | Two POSTs with the same `manifestNo` at the same time → exactly one 201, the rest 409; one shipment stored | Safety (concurrency) | Integration → System | Repeated concurrent stress test + code review |
| R7 | POST response time meets a p95 target with a healthy tariff service; bounded (≈ parcels × 2 s) and still 201 when it hangs | Measurable quality (performance) | System | Repeated timing runs with a settable-delay stub |

---

## R1 – Charge calculation

**Who cares.** Carriers (and their customers) and CampusShop finance. A penny out would repeat on every parcel of every manifest, and finance has to match the tariff service exactly. So the oracle (the thing that says what the right answer is) has **zero tolerance**.

**Level.** The arithmetic is a unit test on `ChargeCalculator`. A system test (POST, then GET) adds two things the unit test can't see. First, validation rejects a weight of 0 or less with a 400 *before* anything is priced. Second, DynamoDB drops trailing zeros (8.50 → 8.5), and the repository puts them back. That second one has only been tested against a mock.

**Approach: boundary value analysis.** The inputs are baseFee, pricePerKg, weightKg, fuelSurchargeRate, and whether a parcel is RATED or UNRATED. Bugs in money code tend to sit at rounding and range edges, so testing right on each edge and just off it finds them with only a few tests.

| Boundary | On point | Off point | Status |
|---|---|---|---|
| Rounding tie (x.xx5) | 1.005 → 1.01 (half-up, not half-even 1.00) | 1.00499… → 1.00 | on: ILP · off: **new** |
| Round once at the end | 0.333 × 3 → 1.00 (not 0.99) | – | ILP |
| Weight lower limit | a tiny weight (0.004 kg) priced → 4.96, not 4.95 | 0 and −1 → 400 | on: **new** (unit + system) · off: ILP |
| Surcharge | 0 | negative rate | 0: ILP · negative: **new**, spec silent |
| Large values | very heavy parcel / large fee | – | **new** |
| Total | one RATED | none RATED → 0.00; mixed → RATED only | none RATED: **new** (through POST) · mixed: ILP |

**Limitations.** The spec's worked example (8.25 + 8.74 = 16.99) is the **only independent oracle**. Every other expected value is my own sum. So if I misread the formula, the code and the test would agree with each other and both be wrong. To soften that, I worked the boundary cases out by hand, and I run the spec's example end to end as a system test. **Finding:** the spec doesn't say what to do with a negative surcharge from the tariff service, and the code doesn't check for one. That's a gap in the requirements, not just the code.

---

## R9 – Concurrent duplicate manifests

**Who cares.** Finance, because a duplicate means the same parcels get **billed twice**, under two different `shipmentRef`s, so nobody can tell which copy is the real one. Carriers, because their listing shows the dispatch twice. Audit, because there are now two "original" manifests. And the failure is **silent**, so it only gets found later.

**Why I suspected it.** The duplicate check is *check-then-act*. `manifestExists` (`ShipmentRegistrationService.java:74`) runs long before the DynamoDB write, with the S3 archive and every tariff call in between. The write does have a condition (`attribute_not_exists(shipmentRef)`), but it only protects the random primary key, not `manifestNo`. I had already flagged the same pattern in my CW3 report.

**Level.** It can't be a unit test. A Mockito mock just replays the answers I scripted, so it would tell both requests "not a duplicate" because I told it to. The race needs a test double that **keeps state** (the `inmemory` repository) and real threads running in parallel. So this is integration (threads → service → in-memory store) and system (parallel HTTP POSTs).

**Approach.** N threads wait at a starting gun (`CountDownLatch`) and then all POST the same manifest at once. A stub tariff service with a delay I can set widens the gap between the check and the write. **Oracle:** exactly one 201, N−1 × 409, one stored shipment. (The test doesn't count S3 objects. A rejected duplicate's file goes through the existing clean-up path: when `put` fails, the archived manifest is removed, which the ILP unit test `failedIndexWriteRemovesTheArchivedManifest` checks with mocks.) Races don't happen every time, so the test is **repeated (≈100 runs) and I report the failure rate**. For example, if the bug showed up in 10 % of runs, five clean runs would still miss it 0.9⁵ ≈ 59 % of the time. But one single run with two 201s is enough to show R9 is broken. Because R9 is my top priority, it also gets a second approach (P&Y ch3): a code review of the check-then-act.

**Limitations.** Passing runs make the bug unlikely, not impossible. The in-memory store sees every save straight away, but the real check queries a GSI (a secondary index), which is **eventually consistent**, so it can briefly give back old data. On AWS, even requests that aren't simultaneous could both get through. So my test **underestimates** the problem.

---

## R7 – Response time

**Who cares.** Carriers, because their dispatch systems wait on the response. If it's slow, they time out and **retry** (see "How R7 and R9 interact" below). Operations, because every slow request holds a server thread. Developers, because without a number, "fast enough" can never pass or fail.

**Target.** The CW2 spec doesn't set one. I reuse my CW3 method: measure first, then set a p95 target with some headroom. At first I didn't want to reuse CW3's number (50 ms), because CW2 makes one network call per parcel. But after measuring (p95 ≈ 7 ms with the healthy tariff), 50 ms still left plenty of headroom, so I ended up with the same number. The target is **my own choice**, and I say so (set in LO4, after a baseline).

**What drives it.** Parcels are priced one after another (`ShipmentRegistrationService.java:104`), with no caching. The connect and read timeouts are 2 s each (`TariffClientConfig.java:22-23`). There's no limit on how many parcels a manifest can have, so if the tariff service hangs, a 100-parcel manifest takes ≈ 200 s. That's a design risk.

**Level.** System, because the time is spread over the whole path (validate → S3 → N tariff calls → DynamoDB), not one unit. It should be tested before release in the closest environment I have; monitoring in production would be on top of that.

**Approach.** Change one thing at a time: parcels (1, 10, 50) × tariff delay (fast / slow / hanging). Throw away the warm-up runs (the JVM is slow at first), then do ~100 runs each and report the **median and p95**, not the mean, because one slow outlier drags the mean up. Worst-case oracle: ≈ N × 2 s, and still a 201 with every parcel UNRATED.

**What I actually ran (see LO3).** I cut the plan above to fit the time: 10 parcels only, with a healthy (0 ms) and a slow (50 ms per call) tariff. I didn't run the hanging case or the 1- and 50-parcel counts; they're listed as gaps in LO4.

**Limitations.** A laptop, an in-memory store and no real network all make the timings **optimistic** (LocalStack copies how AWS behaves, not how fast it is). I choose the stub's delay myself, so the result is only as realistic as my guess. It's one client at a time (no load), and I have no real data on manifest sizes.

---

## How R7 and R9 interact
1. Request A passes the duplicate check and then gets stuck pricing, because the tariff service is slow. It isn't in DynamoDB yet.
2. The carrier's system times out and retries, which sends request B.
3. B's duplicate check finds nothing, because A hasn't been saved yet.
4. Both return 201 → **two shipments, double billing**, and no error anywhere.

So a **performance** problem (R7) turns into a **safety** problem (R9), and the slower the tariff service, the wider the window. That's why R9's test uses a slow stub, and why R9 is the top priority in LO2.

---

## Other requirements (not carried forward)
| ID | Requirement | Type / level | Evidence |
|---|---|---|---|
| R3 | Sequential duplicate → 409, nothing written | Safety / integration, system | ILP: `duplicateManifestIsRejectedBeforeAnythingIsWritten` |
| R4 | DynamoDB write fails → S3 copy removed, 500 | Safety / integration | ILP: fault injection in `ShipmentRegistrationServiceTest` |
| R5 | Tariff 404/5xx/timeout/down → parcel UNRATED, still 201 | Robustness / unit → system | ILP: `RestTariffClientTest` (real local HTTP stub) |
| R6 | Bad input → 400 naming the JSON field | Robustness / system | ILP: `invalidManifestsAreRejected` etc. |
| R8 | Tariff DTO stays in `client`; controllers never call AWS/tariff directly | Qualitative (maintainability) / structural | Code review in LO5 |
