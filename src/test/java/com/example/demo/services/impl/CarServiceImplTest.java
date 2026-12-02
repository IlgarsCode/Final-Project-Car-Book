package com.example.demo.services.impl;

import com.example.demo.repository.CarReviewRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CarServiceImplTest {

    private static CarReviewRepository.RatingCountView row(Integer rating, long cnt) {
        return new CarReviewRepository.RatingCountView() {
            public Integer getRating() { return rating; }
            public long getCnt() { return cnt; }
        };
    }

    @Test
    void reviewStatsFromGroupedCounts() {
        var stats = CarServiceImpl.reviewStats(List.of(row(5, 2), row(4, 1), row(1, 1)));

        assertThat(stats.getTotal()).isEqualTo(4);
        assertThat(stats.getCount5()).isEqualTo(2);
        assertThat(stats.getCount3()).isZero();
        assertThat(stats.getPercent5()).isEqualTo(50);
        assertThat(stats.getPercent4()).isEqualTo(25);
        assertThat(stats.getPercent1()).isEqualTo(25);
    }

    @Test
    void noReviewsMeansZeroEverywhere() {
        var stats = CarServiceImpl.reviewStats(List.of());
        assertThat(stats.getTotal()).isZero();
        assertThat(stats.getPercent5()).isZero();
    }
}
