package net.bai.cpi18n.translate;

import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Lazily interleave configured phrases and frequent UI without materializing the locale product. */
public final class PrewarmBatch<T> {
    private final List<String> phrases;
    private final List<String> locales;
    private final List<T> samples;
    private int phrase, locale, sample, remaining;
    private boolean preferSample;

    public PrewarmBatch(List<String> phrases, List<String> locales, List<T> samples, int requestsPerMinute) {
        this.phrases = phrases;
        this.locales = locales;
        this.samples = samples;
        remaining = Math.min(64, requestsPerMinute / 4);
    }

    private boolean hasPhrase() {
        return phrase < Math.min(256, phrases.size()) && !locales.isEmpty();
    }

    public boolean hasMore() {
        return remaining > 0 && (hasPhrase() || sample < samples.size());
    }

    /** A cache hit counts against this tick's CPU allowance but not the round's network budget. */
    public void tick(BiPredicate<String, String> manual, Predicate<T> automatic) {
        for (int i = 0; i < 4 && hasMore(); i++) {
            boolean submitted;
            if (sample < samples.size() && (preferSample || !hasPhrase())) {
                submitted = automatic.test(samples.get(sample++));
                preferSample = false;
            } else {
                String value = phrases.get(phrase);
                submitted = value != null && value.length() <= 300 && !value.trim().isEmpty()
                        && manual.test(value.trim(), locales.get(locale));
                if (++locale == locales.size()) {
                    locale = 0;
                    phrase++;
                }
                preferSample = true;
            }
            if (submitted) remaining--;
        }
    }
}
