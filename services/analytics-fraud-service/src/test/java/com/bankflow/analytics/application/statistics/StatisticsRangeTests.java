package com.bankflow.analytics.application.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bankflow.analytics.application.statistics.exception.InvalidStatisticsRangeException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Fenêtre de lecture : défauts, bornes, erreurs. */
class StatisticsRangeTests {

    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-17T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void sansParametreLaFenetreEstLes30DerniersJours() {
        var range = StatisticsRange.of(null, null, CLOCK);

        assertThat(range.to()).isEqualTo("2026-12-17");
        assertThat(range.from()).isEqualTo("2026-11-18");
    }

    @Test
    void avecSeulLeToLeFromVautLes30JoursPrecedents() {
        var range = StatisticsRange.of(null, "2026-01-31", CLOCK);

        assertThat(range.to()).isEqualTo("2026-01-31");
        assertThat(range.from()).isEqualTo("2026-01-02");
    }

    @Test
    void unePlageDe366JoursEstAcceptee() {
        var range = StatisticsRange.of("2025-12-17", "2026-12-17", CLOCK);

        assertThat(range.from()).isEqualTo("2025-12-17");
    }

    @Test
    void unePlageDePlusDe366JoursEstRefusee() {
        assertThatThrownBy(() -> StatisticsRange.of("2025-12-15", "2026-12-17", CLOCK))
                .isInstanceOf(InvalidStatisticsRangeException.class);
    }

    @Test
    void unFromApresLeToEstRefuse() {
        assertThatThrownBy(() -> StatisticsRange.of("2026-12-18", "2026-12-17", CLOCK))
                .isInstanceOf(InvalidStatisticsRangeException.class);
    }

    @Test
    void uneDateNonIsoEstRefusee() {
        assertThatThrownBy(() -> StatisticsRange.of("17/12/2026", null, CLOCK))
                .isInstanceOf(InvalidStatisticsRangeException.class);
    }
}
