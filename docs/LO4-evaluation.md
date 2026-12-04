# LO4 – The limits of my testing

LO4 asks how good my testing really is, where it falls short, and what it would take to do better:
- 4.1 gaps: what I didn't or couldn't test, and how I'd fix it.
- 4.2 targets: what "good enough" means for each requirement, and WHY I picked that number.
- 4.3 achieved vs target: did I hit it, and if not, why not.
- 4.4 what it would take: how to close the gaps.
- "Statistical methods where appropriate": for me, that's the R9 failure rate and the R7 percentiles.

The big idea: testing can't prove a requirement holds. It can only make it more believable. So LO4 is me being honest about how much more believable my tests make it.

The course material this leans on (the tutorial says to read these):
- P&Y ch 9, adequacy criteria. Coverage is a yardstick for "have I tested enough?", not a proof.
- P&Y ch 16, fault-based testing, which is what mutation testing (PIT) does.
- P&Y ch 22, statistical testing. It needs a real usage profile and LOTS of samples, and "ultra-reliability can seldom be demonstrated by testing".

---

## 4.1 Gaps (worst first)

The tutorial lists kinds of gap: no data, no tools, not enough computing, and not enough development resource (time). I've tagged each gap in brackets.

| # | gap | why it matters | fix |
|---|---|---|---|
| 1 | **R9 DynamoDB not fixed** (time) – only the in-memory store has the check+save in one step | the real system can still take a duplicate → double charge | guard record keyed on manifest no., written in the same transaction as the shipment, DynamoDB refuses if it exists |
| 2 | **no real AWS / LocalStack tests** (tools) – S3 + DynamoDB only ever tested with mocks or in-memory fakes | mocks only do what I tell them → can't show real behaviour (e.g. DynamoDB index lagging behind, so even *one-after-another* duplicates could slip through) | LocalStack in CI (Docker) running the R9 test against real-ish DynamoDB |
| 3 | **crash between the S3 save and the DynamoDB save** (tools, time) | app dies in the middle → raw file saved but no shipment → orphan file, never cleaned up | can't really unit test a crash; kill the process mid-request in a test env, or a clean-up job + test for it |
| 4 | **R7 only on my laptop, one client, fake tariff** (data, computing) – no hanging case, no load, no real latency numbers | timings are optimistic. one request at a time says nothing about 50 carriers at once | run in a prod-like env, load tool (e.g. JMeter/Gatling) with many clients, use real tariff latency data |
| 5 | **R1 oracle = me** (data) – expected values worked out by hand | if I misread the formula, my test + code are wrong together | 2nd independent oracle: spreadsheet / someone else's calc / finance's own numbers |
| 6 | **R1 requirement holes** (data – no answer from stakeholder) – negative surcharge → negative charge; no max weight or max parcels in the spec | can't test a boundary that isn't defined | ask the stakeholder, add the rule, then BVA it |
| 7 | **Mutation testing's default mutators barely touch the charge formula** (tools) – only 1 mutant in `ChargeCalculator` | 96.7% mutation score says almost nothing about R1 | reran mutation testing with ALL mutators → see 4.3 |
| 8 | small leftovers (time): error message text unchecked (`ManifestReader:77`), 2 code paths never run (wrong content type handler, DB row with missing file) | small bugs could hide there | 3 small tests |
| 9 | **no CI** (tools) – tests only run when I remember | a regression could go unnoticed | pipeline (LO5) |

---

## 4.2 Targets

| what | target | why |
|---|---|---|
| R1 boundaries | every boundary I identified tested on + just off (100%) | money, zero tolerance, cheap to test |
| R1 formula mutants (strong mutators) | 100% of `ChargeCalculator` mutants killed | the most important code, only 4 lines → no excuse |
| line coverage (overall) | ≥ 90% | standard-ish level, high because the code is small |
| branch coverage (overall) | ≥ 85% | branches are harder to hit than lines; defensive branches (e.g. a tariff reply missing a fee) need special set-up |
| mutation score (overall, default mutators) | ≥ 90% | coverage only says the code ran, this says the results were checked |
| R9 | 0 duplicates in 100 bursts made hard on purpose (5 identical POSTs at the exact same instant, tariff slowed 5ms per call to widen the gap) + the fix shown safe by reading the code (check + save = one locked step) | a duplicate = double charge. testing alone can't prove a race is gone (see the stats below), so the target is the test and the reasoning together |
| R7 | p95 ≤ 50ms, 10 parcels, healthy tariff | the spec gives no number, so I measured first (7ms), then picked one with room for a real server + AWS. same as CW3 |

---

## 4.3 Achieved vs target

| what | target | achieved | met? |
|---|---|---|---|
| R1 boundaries | 100% | all identified ones on + off ✓ (but max weight undefined → can't test) | ✓ (with a gap) |
| R1 formula mutants | 100% | **23/23 killed** (all mutators) | ✓ |
| line coverage | ≥ 90% | 93.7% | ✓ |
| branch coverage | ≥ 85% | 87.5% | ✓ |
| mutation (default) | ≥ 90% | 96.7% (89/92) | ✓ |
| R9 (in-memory) | 0 in 100 + reasoning | 0/100, and without the fix the same test fails 100/100 → the test can see the bug | ✓ |
| R9 (DynamoDB, the real one) | same | not fixed, not tested | ✗ |
| R7 | p95 ≤ 50ms | 2–10ms over 7 runs (3 baseline + 4 full-suite) | ✓ but laptop only |

Notes:
- Coverage and mutation look great, but they're measured against **fakes**, so they don't cover gaps 1–3 at all.
- The lowest branch coverage is in `RestTariffClient` 62.5% (5/8) and `ManifestReader` 78.6%.
- R7 "met" only means met **on my laptop**. The real target would need checking in an environment like production.

### Mutation testing with ALL mutators (3 Dec)
- With the default mutators, the mutation tool made 92 mutants and scored 96.7%. But only **1** of them was in `ChargeCalculator`, because by default it doesn't touch BigDecimal maths.
- So I reran it with every mutator on (`-Dmutators=ALL`, report in `docs/reports/pit-all/`):
  - **ChargeCalculator: 23/23 killed.** It swaps add and multiply, drops the rounding, changes constants, and my R1 tests catch all of it ✓
  - Overall it's 594/691 = **86%**. That's lower because ALL makes loads of fussy mutants, e.g. in error handlers and logging.
  - The most mutants left alive are in `ManifestReader` 38/61, `ProblemReportAdvice` 54/70 and `ShipmentRegistrationService` 80/93.
- What I learned: a high mutation score depends on WHICH mutators you use. The default number flattered my suite where it mattered least, and said nothing about where it mattered most.

### The statistics
**R9 – what do 100 clean runs actually tell me? (the rule of three)**
- 0 failures in n runs lets me be 95% sure the real failure chance is below about **3/n**.
- So 100 runs means below 3%.
- To say "below 0.1%" I'd need about 3,000 clean runs, and for "below 0.01%" about 30,000. It never reaches 0.
- So I'm NOT chasing a bigger number. P&Y ch 22 says the same: very high reliability "can seldom be demonstrated by testing", and a statistical result only means something if the runs look like real use. Mine don't, because 5 identical requests at the exact same instant is a worst case I made on purpose, not real traffic.
- What I do instead:
  - I test the worst case on purpose (starting gun + slow tariff), so the bug shows up if it's there.
  - I check the test can actually see the bug (with the fix out, it fails 100/100).
  - I argue the fix is right by reading it: the check and the save happen in one locked step, so two requests can't both get through.
- The stats are there to show WHY testing alone isn't enough, not as a target to hit.

**R7 – how sure am I about the p95?**
- The p95 of 100 runs is the 95th fastest, so only 5 runs are slower. It rests on those slowest few runs, so one hiccup moves it.
- 7 runs gave a p95 between 2 and 10ms. It moves a bit from run to run, but it's always miles under 50, so I'm confident about it on the laptop.
- More runs (e.g. 1,000) would pin it down better.

---

## 4.4 What it would take
- **R9 for real:** build the DynamoDB guard fix (a database rule that refuses a second copy, so it's safe by design and not by luck), and run the R9 test against it on LocalStack in CI.
- **The crash case:** fault injection that kills the app between the two saves, plus a clean-up job that is tested.
- **R7 for real:** a staging environment on real AWS, a load tool with many clients, and real tariff timings and manifest sizes (e.g. from monitoring). That's the "usage profile" P&Y ch 22 says you need.
- **R1:** an independent oracle (a finance spreadsheet), an answer from the stakeholder on negative surcharges and a max weight, and the stronger mutators kept on for `ChargeCalculator`.
- **Leftovers:** 3 small tests for the bits that never run.
- **Everything:** CI, so it all runs on every push (LO5).
