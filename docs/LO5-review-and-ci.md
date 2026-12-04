# LO5 – Code review and CI pipeline

LO5 is the **reduced** version this year (Ed #52):
- 5.1: pick review criteria, apply them to some code, and list the issues found.
- 5.2: **describe** a CI pipeline. Building it is NOT required.
- 5.3: which tests go in which stage, and what level of testing CI needs.
- 5.4: what issues the pipeline would catch, with examples.

The course material: the test automation and code review lecture (a checklist and a review process), and P&Y ch 18 (inspection) and ch 23 (tools). The tutorial's point is that **review finds things testing can't**, so it adds confidence where the tests run out.

---

## 5.1 Code review

### What I reviewed, and why
- `ShipmentRegistrationService`, because it's the heart of R9 and R7 (the duplicate check, the saving and the pricing loop).
- `RestTariffClient` (and `TariffClientConfig`), because it covers R5 and R7 (timeouts and failures) and feeds R1.
- A quick pass over the whole codebase, for R8 (the package rule) and leftovers.

### Process (the lecture's review steps, cut down)
- Prepare: the code, its tests, and the requirement it serves.
- Check: go through it line by line against the checklist.
- Report: the issues table below.
- Follow up: a to-do list (fixed / LO4 gap / leave it).
- **Limit:** I reviewed my own code. The lecture's process has a separate reviewer, and a second person would catch what I'm blind to.

### Checklist
From the lecture:
1. Meaningful names?
2. All data errors considered and tested?
3. All exceptions handled?
4. Types used consistently?
5. Properly formatted and tidy?

Added for MY requirements:

6. (R9) Any check-then-act? (Check something, do slow stuff, then act on the old answer.)
7. (R7) Anything unbounded, or slow per item? (Loops over input, timeouts, no limits.)
8. (R1) Is money always `BigDecimal`, and rounded once?
9. (R8) Do layers only talk to the layer below? (controller → service → client/repository)

### What I found

| # | where | checklist | issue | would a test find it? | what next |
|---|---|---|---|---|---|
| 1 | `ShipmentRegistrationService:74` → `:127` | 6 | **check-then-act**: duplicate check at line 74, save at line 127, slow work in between → two copies can both pass | only with a special concurrency test (took my R9 scaffolding). a normal test never would | fixed in-memory; DynamoDB = LO4 gap |
| 2 | `ShipmentRegistrationService:90` → `:127` | 3 | app **crashes** between S3 save and DynamoDB save → orphan file, never cleaned up. the catch only runs for exceptions, not a dead process | no, can't crash the JVM in a unit test | LO4 gap (clean-up job) |
| 3 | `ShipmentRegistrationService:104` | 7 | pricing loop is **one parcel at a time, no limit on parcels**. tariff hanging → 2–4s × N (see #8). 100 parcels ≈ 200–400s | R7 measured the slow case, but only for 10 parcels. review spots the "no upper limit" | ask stakeholder for a max parcels rule |
| 4 | `RestTariffClient:63` | 2 | checks fees aren't null, but **not that they're ≥ 0** → negative surcharge = negative charge | yes – my R1 test found the same thing | fix: negative = invalid → UNRATED |
| 5 | `ShipmentRegistrationService:129` | 3 | **new, from my R9 fix:** a concurrent duplicate now arrives as an exception from `put` → caught by the general catch → logged as **ERROR + stack trace** ("Registration failed"). a normal duplicate is a WARN. R9 run: 400 ERROR lines for 100 runs | no, tests check the 409, not the log level | **to-do:** catch `DuplicateManifestException` first, log WARN |
| 6 | main code: 7 files, 26 places | 5 | leftover template `TODO: implement` comments in finished code → misleading for the next person | no | **to-do:** delete them |
| 7 | `ShipmentRegistrationService:99` | 1 | list called `rated` holds RATED **and** UNRATED parcels | no | **to-do:** rename `parcelsWithPrices` or similar |
| 8 | `TariffClientConfig:22-23` | 7 | connect + read timeout both 2s → a call can take **up to ~4s**, not 2s | no | note it in R7 (worst case ≈ 4s × parcels) |
| ✓ | controllers | 9 | controllers only import `dto`, `exception`, `service`. tariff DTO only used in `client` + `mapper` (where it's converted). **R8 holds** | not without a rule test | automate in CI (ArchUnit, see 5.3) |
| ✓ | everywhere | 8 | money is `BigDecimal` throughout, rounded once in `ChargeCalculator`, total rounded to 0.00 | yes (R1 tests) | – |
| ✓ | `RestTariffClient` | 3 | every failure (404, 5xx, timeout, bad JSON, missing fee) → empty → UNRATED, never throws | yes (ILP tests) | – |

What I took from it:
- The review found **3 things no normal test would** (#2 the crash, #5 the log level, #3 no limit), and it confirmed R8, which I had no test for.
- #1 was found by BOTH, so review and testing back each other up.
- #5 is a bug my own fix brought in. A reviewer reading the change would spot it, but the green test didn't.

### To-do list (review follow-up, not done yet)
- [ ] #5 duplicate from `put` → catch `DuplicateManifestException` before the general catch, log WARN not ERROR
- [ ] #6 delete the 26 leftover template TODO comments in the main code
- [ ] #7 rename `rated` → something that says it holds RATED + UNRATED
- I left these on purpose. They're small, and the review process ends with a to-do list for the programmer. The bigger ones (#1 DynamoDB, #2 crash, #3 parcel limit, #4 negative tariff) are LO4 gaps.

---

## 5.2 CI pipeline design (`dispatch-hub/.gitlab-ci.yml`)

```
push ──▶ build ──▶ test ──────────────▶ (main only) performance ──▶ (main only) system
                   unit + integration                R7 timing                     real image + LocalStack
                   + R9 ×100                                                       + tariff service
                   + coverage gate                 (nightly) mutation (PIT ≥ 90%)
```

| stage | runs | when | blocks? | why there |
|---|---|---|---|---|
| build | `./mvnw compile` | every push | yes | cheapest check first |
| test | all tests except R7 + JaCoCo gate (line ≥ 90%, branch ≥ 85%) | every push | yes | fast (~1 min), catches most bugs. R9 belongs here: a duplicate = money |
| performance | R7 (p95 ≤ 50ms) | main only | yes | shared runners give noisy timings → own runner (`tags: [perf]`), not on every push |
| mutation | mutation testing, fails < 90% | nightly | yes | slow (minutes) |
| system | build image → LocalStack + reference tariff service → POST a manifest → check it's stored (`dry_run.sh` from ILP) | main only | yes | the only stage with real(-ish) AWS behaviour, but slow + needs Docker |
| (planned) | R9 against LocalStack DynamoDB | – | – | once the DynamoDB fix exists (LO4 gap) |

Why I designed it like this:
- **Fast first, slow later.** That's the test pyramid from the lecture: lots of fast unit tests on every push, and a few slow system tests.
- **Nothing is `allow_failure`.** The course's sample pipeline has `allow_failure: true` on its test job, which means the tests can fail and the pipeline still goes green. I avoided that on purpose.
- My LO4 targets are the gates: coverage 90/85 (JaCoCo), mutation 90 (default mutators) and R7 p95 ≤ 50ms. The one that isn't gated is R1's 23/23 with all mutators (I checked that by hand in LO4).

How I'd build it: push the repo to GitLab, register a runner (Ed #56 says to install your own), use a Docker executor for the system stage, and add a schedule for the nightly mutation job.

---

## 5.3 What's automated, and what level CI needs
- It's in `pom.xml` now: `./mvnw verify` **fails the build** if line coverage is under 90% or branch coverage is under 85% (the JaCoCo check), so CI just has to run it.
- Every push runs unit, integration and R9. That's the level CI must have, because those tests are fast and they catch the money bugs (R1, R9).
- R7, mutation testing and the system test are too slow or too noisy for every push, so they run on main or nightly.
- Not automated: the code review (it needs people) and R8 (review only so far). An ArchUnit test would automate R8, and it would fail the `test` stage if a controller imported a repository.

## 5.4 Does it work? What it would catch

What I checked locally:
- `./mvnw verify`: 167 test runs pass, and it says "All coverage checks have been met" ✓
- With the gate raised to 95% branch, the **build fails**: `branches covered ratio is 0.87, but expected minimum is 0.95` ✓ (so the gate really does bite)

![coverage gate passing at my targets, then failing at 95%](screenshots/coverage-gate.png)

- The screenshot is the two gate runs in IntelliJ on 3 Dec (run configs 2 and 3), cropped to the end of each run. The full logs are from an earlier identical pair of runs: `screenshots/coverage-gate-pass.log` and `screenshots/coverage-gate-95-fail.log`.

What each stage would catch, with examples:

| change someone makes | caught by | how I know |
|---|---|---|
| remove the R9 fix (or a refactor breaks it) | test stage, `R9ConcurrencyTest` | fix out → fails 100/100 (LO3) |
| switch rounding HALF_UP → HALF_EVEN | test stage, `roundsHalfUpNotHalfEven` | swapped it locally → that test failed (1 of 9), then restored |
| swap + and × in the charge formula | test stage, R1 tests | mutation testing, all mutators: 23/23 `ChargeCalculator` mutants killed |
| delete tests / add untested code | test stage, coverage gate – **only** if coverage drops below 90% line / 85% branch (now 93.7 / 87.5) | gate failed at 95% (above) |
| weaker tests over time | nightly mutation < 90% – default mutators only, so R1's 23/23 (all mutators) is **not** re-checked | the mutation score threshold |
| a change that makes POST slow (e.g. extra tariff calls) | performance stage – **only** a big slowdown (p95 is 2–10ms, limit 50ms, so it needs about +40ms) | R7 numbers (LO3/LO4) |
| app doesn't start with real config / wrong table names | system stage | `dry_run.sh` hits real LocalStack + tariff image; since 4 Dec it exits 1 when a check fails (before, it printed FAIL and the job still passed) |
| NOT caught: DynamoDB duplicate race, crash mid-request, log level (#5) | – | LO4 gaps + review |

- **Limit:** the pipeline has never run on a real GitLab runner, and the system job's commands haven't been run in CI at all.
