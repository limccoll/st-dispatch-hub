# LO3 – Test log

I ran everything from `dispatch-hub/`. The test helpers in `support/` (the fake tariff service, the starting gun and the stopwatch) and the commands I use are explained in [`LO3-tooling-guide.md`](LO3-tooling-guide.md).

---

## Starting point – just the ILP tests
- 58 tests, and they all passed.
- JaCoCo (how much of the code the tests actually run) gave lines 93.7% and branches 87.0%.
- Mutation testing with PIT (it plants small fake bugs, called mutants, and checks whether a test notices) caught 87 of 91, so 95.6%.
- The interesting bit was which ones got missed:
  - in the tariff range check (TRF-1 to TRF-500), the mutation tool changed `<` to `<=` and no test noticed.
  - So the edges of that range were never properly tested, and that fed into R1.

---

## R9 – the same manifest sent twice at the same time

**What should happen:** 1 accepted (201), the rest rejected (409), and 1 shipment saved.

**The test:** `R9ConcurrencyTest.acceptedOnce`
- The whole app is running, with real HTTP.
- 5 threads send the same manifest, and a starting gun makes them all go at once.
- The fake tariff waits 5ms per parcel, and there are 10 parcels. That widens the gap between "is it a duplicate?" and "save".

### Run 1 – FAIL (I expected this)
```
R9 statuses: [201, 201, 201, 201, 201]
```

![R9 failing with the fix removed](screenshots/r9-red-no-fix.png)

- The screenshot is a re-run in IntelliJ on 3 Dec, with the fix taken out again (config "5 R9 concurrency x100"), so the red step is shown and not just described. I put the fix back straight after, and the full suite was green again (167/167).
- All 5 were accepted (5 × 201). In real use, that means it's stored 5 times and the carrier is charged 5 times. (The test stops at the 201 count, so only "accepted" is measured.)
- Why it happens: the code does the check, then the slow stuff (saving the file, pricing the parcels), and only saves at the end.
  - All 5 did the check before any of them had saved, so all 5 thought "not a duplicate".
  - This is **check-then-act**.

### The fix
- `InMemoryShipmentRepository.put` is now `synchronized`, and it refuses a second shipment with the same manifest number.
- So the check and the save are now one step, and two requests can't overlap inside it.
- Nothing else was needed, because the existing error handling already deletes the loser's file and returns a 409.
- This is TDD: red, then the fix, then green. The test stays in as a regression test.

### Run 2 – PASS
```
R9 statuses: [409, 409, 201, 409, 409]
```
1 in, 4 out, 1 saved ✓

![R9 passing 100 of 100 with the fix back in](screenshots/r9-green-with-fix.png)

- The screenshot is the IntelliJ run straight after putting the fix back (3 Dec): 100 of 100 bursts pass.

### 100 runs
- Races don't happen every time, so one pass doesn't mean much.
- So the test is now `@RepeatedTest(100)`.
- I also took the fix out for a bit, to check the test can actually see the bug, and then put it back.

| fix | delay | parcels | failed | accepted per run |
|---|---|---|---|---|
| in | 5ms | 10 | **0/100** | 1 every time |
| out | 5ms | 10 | **100/100** | 5 every time |
| out | 0ms | 10 | 100/100 | 5 every time |
| out | 0ms | 1 | 100/100 | mostly 5, few 4s + 3s |

- With the fix in, 100 clean runs. That's good evidence, but it's NOT proof (there could be a race the test can't trigger).
- With the fix out, it was caught every time, even with 0 delay. The HTTP calls to the fake tariff are already a big enough gap.
- With a tiny gap (1 parcel, 0ms), some requests start losing the race, so a bigger gap makes the bug show up more reliably.
- I kept 5ms and 10 parcels as a safety margin, because a faster machine or a CI server might shrink the gap.
- It takes about 13s.

### Still broken
- I only fixed the **in-memory** store (the one the tests use).
- The real **DynamoDB** store has the same check-then-act problem.
- How I'd fix it: save a "this manifest number is taken" record in the same transaction, so DynamoDB refuses it if it's already there.
- Not built, so it's a gap in LO4.

---

## R1 – the charge formula

**What should happen:** (base fee + price per kg × weight) × (1 + surcharge), rounded half-up to 2dp, once, at the end.

**Approach:** boundary values
- Money bugs live at the edges (rounding, a tiny weight, huge numbers).
- So I test on each edge and just past it.
- The ILP tests already had one side of most edges, so I added the other side.

| test | level | checks | expect | result |
|---|---|---|---|---|
| `justBelowHalfRoundsDown` | unit | just under rounding point | 1.00499 → 1.00 | ✓ |
| `smallestWeightIsPriced` | unit | tiny weight | 0.004kg → 4.96 (4.95 = weight ignored or rounded early) | ✓ |
| `largeValuesStayExact` | unit | huge weight | 10,000kg → 13204.95 | ✓ |
| `negativeSurchargeIsNotRejected` | unit | surcharge < 0 | −1.50 → −5.00 | ✓ but see below |
| `catalogEdgesExist` | unit | first + last tariff code | TRF-1, TRF-500 exist | ✓ |
| `allUnratedTotalIsZero` | system | nothing could be priced | total 0.00 | ✓ |
| `smallestWeightIsPricedEndToEnd` | system | tiny weight via real POST | 0.004kg → 201, 4.96 | ✓ |

- I worked out every expected number by hand (the working is in the test comments). Only 16.99 comes from the spec.
  - This matters, because if I had just copied what the code printed, the test and the code would agree even if both were wrong (the oracle problem).
- **Found:** a negative surcharge gives a **negative charge**.
  - The spec says nothing about it and nothing checks for it, so it's a hole in the requirements, not a failing test.
  - My fix idea: treat any negative tariff value as broken, so the parcel is UNRATED.
- Mutation testing: the range-check mutant that was missed at the start is now caught by `catalogEdgesExist` ✓

---

## R7 – how fast a POST is

**What should happen:** the spec doesn't say, so I measured first and picked the target myself.

**The test:** `R7TimingTest`
- It sends a new 10-parcel manifest 110 times.
- It throws away the first 10 (Java is slow while it warms up) and times the other 100.
- Once with the tariff answering instantly, and once with 50ms per call.
- Every run must return 201, so a quick error can't count as a quick answer.
- It reports the median (the typical time) and the p95 (95 of 100 requests are faster than this), not the average, because one slow outlier drags the average up.

| tariff | median | p95 |
|---|---|---|
| healthy 0ms | 4ms | 7ms |
| slow 50ms/call | ~580ms | ~600ms |

- I ran it 3 times and it barely moved. Later full-suite runs (3–4 Dec) gave a p95 of 2–10ms with the healthy tariff; they're all in `numbers.md` §6.
- Nearly all the time goes on the tariff service. My code takes about 4ms, and the slow tariff pushes it over half a second.
- The slow case checks itself: parcels are priced one at a time, so 10 × 50ms can't be under 500ms, and the test asserts that ✓
- **Target: p95 ≤ 50ms** (10 parcels, healthy tariff)
  - That's about 7× what I measured, which leaves room for a real server and real AWS being slower.
  - It's the same number as CW3.
  - It's in the test now, and it passes (7ms).
- What I didn't measure: the tariff hanging (2s × 10 = 20s per run, too slow to do 100 times), other parcel counts, lots of carriers at once, and real AWS.
- A laptop and an in-memory store make everything look faster than it really is.

---

## Where I am now

| | start | now |
|---|---|---|
| tests | 58 | 68 (R9 runs 100× inside that) |
| lines | 93.7% | 93.7% |
| branches | 87.0% | 87.5% |
| mutation | 95.6% (87/91) | 96.7% (89/92) |
| R7 p95 healthy | – | 2–10ms over 7 runs (target ≤ 50) |
| bugs | – | 1 fixed (R9 in-memory), 1 open (R9 DynamoDB), 1 req gap (neg surcharge) |

![all 167 test runs passing, then the coverage gate, IntelliJ, 3 Dec](screenshots/all-tests-pass.png)

- The screenshot is my own IntelliJ run of `./mvnw verify` on 3 Dec (run config "1 All tests + coverage gate"): 167 runs, 0 failures, and the gate is met.

![JaCoCo coverage report, 3 Dec](screenshots/jacoco-coverage.png)

- The screenshot is the JaCoCo report after the full run on 3 Dec. Lines: 25 of 397 missed (93.7%). Branches: 7 of 56 missed (87.5%, shown rounded as 87%). `config` is low because the AWS setup never runs in the tests.

![Mutation testing, default mutators, 3 Dec](screenshots/pit-default.png)

- The screenshot is mutation testing with the default mutators: 89 of 92 killed (97%). Only 1 mutant lands in ChargeCalculator here.

![Mutation testing, all mutators, service package](screenshots/pit-all-service.png)

- The screenshot is the same code with every mutator on (`-Dmutators=ALL`): ChargeCalculator, the money code, is 23 of 23. ManifestReader is the weak one (38/61).

- The mutation tool still misses 1 mutant in `ManifestReader`, because nobody checks the text of the error message.
- Two bits of code never run at all: the wrong-content-type error handler, and "the database has the shipment but its file is missing".
- What the numbers DON'T say:
  - Coverage means the code was run, not that the result was checked. That's why I used mutation testing too.
  - It's all against fakes (in-memory stores, a fake tariff), so it doesn't prove real AWS behaves the same way.
