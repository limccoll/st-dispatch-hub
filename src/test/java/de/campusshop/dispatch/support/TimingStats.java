package de.campusshop.dispatch.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Records how long things take and reports the median and 95th percentile (p95). */
public final class TimingStats {

    private final List<Long> millis = new ArrayList<>();

    public void time(Runnable action) {
        long start = System.nanoTime();
        action.run();
        millis.add((System.nanoTime() - start) / 1_000_000);
    }

    public long median() {
        return percentile(50);
    }

    public long p95() {
        return percentile(95);
    }

    public String summary() {
        return "n=%d, median=%d ms, p95=%d ms".formatted(millis.size(), median(), p95());
    }

    // nearest rank: p95 of 100 samples is the 95th smallest
    private long percentile(int p) {
        List<Long> sorted = new ArrayList<>(millis);
        Collections.sort(sorted);
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(rank - 1);
    }
}
