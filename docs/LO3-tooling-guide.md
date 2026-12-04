# LO3 – Test setup

## Why it exists
- R7 and R9 need things the real world won't give me on demand:
  - a tariff service I can slow down,
  - 5 requests landing at the exact same moment,
  - and a stopwatch.
- So I have a small bit of test-only code in `src/test/.../support/` (it never ships with the app).
- It doesn't check anything itself. It's just setup that the tests use.

## The 4 helpers

**`StubTariffController` – a fake tariff service**
- The app serves it to itself, so my real tariff client still does real HTTP with real timeouts.
- It has the same prices as the simulation catalogue (TRF-1 to TRF-500; anything else is "not found").
- The knob is `delayMillis`: every answer waits that long.
- Over 2000ms, the app gives up and the parcel is UNRATED.

**`StubTariffSetup` – starts the whole app wired to the fake**
- It's a base class, and both R7 and R9 extend it.
- It uses port 18080 and the in-memory stores (no AWS), with the tariff client pointed at the fake.
- `postManifest(body)` sends a manifest and gives back the status code.
- `manifest(number, carrier, parcels)` builds a valid manifest, so the tests only have to say what matters to them.

**`Concurrently.run(n, task)` – a starting gun**
- It runs the same task on n threads.
- They all wait at a gate and are released together.
- Without the gate, thread 1 might finish before thread 5 even starts, and there would be no race to catch.

**`TimingStats` – a stopwatch**
- `time(...)` times one request.
- `median()` is the typical time, and `p95()` is the time that 95 of 100 requests beat.

## Which test uses what
- `R9ConcurrencyTest.acceptedOnce`: 5 threads, the same manifest, and only 1 may get in. Repeated 100 times.
- `R7TimingTest.healthyTariff` / `slowTariff`: 100 timed POSTs, with the fake at 0ms and at 50ms. The healthy one must hit p95 ≤ 50ms.
- R1 doesn't need any of this. It's plain unit tests in `ChargeCalculatorTest`, plus 2 end-to-end tests in `ShipmentApiIntegrationTest`.

- The test names end in `ConcurrencyTest` / `TimingTest` on purpose, so the mutation tool (PIT) skips them (slow tests × every mutant would take forever).

## Commands (from `dispatch-hub/`)
```bash
./mvnw test                                   # everything + coverage → target/site/jacoco/index.html
./mvnw test -Dtest=R9ConcurrencyTest          # one class
./mvnw test-compile org.pitest:pitest-maven:mutationCoverage   # mutation → target/pit-reports/index.html
```

## Things to remember
- All the tests share `delayMillis`, so each test sets it at the start and puts it back to 0 afterwards (`@AfterEach`).
- Every R9 run uses a fresh manifest number. Otherwise run 2 would just be a duplicate of run 1.
- The full suite takes about 1.5 min now, mostly R7 (~62s) and R9 (~13s).
