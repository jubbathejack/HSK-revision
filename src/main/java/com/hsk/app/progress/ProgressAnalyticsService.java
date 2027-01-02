package com.hsk.app.progress;

import com.hsk.app.progress.ProgressAnalyticsModels.DueForecastDayDto;
import com.hsk.app.progress.ProgressAnalyticsModels.ExamReadinessDto;
import com.hsk.app.progress.ProgressAnalyticsModels.HandwritingMasteryDto;
import com.hsk.app.progress.ProgressAnalyticsModels.HeatmapDayDto;
import com.hsk.app.progress.ProgressAnalyticsModels.MockExamHistoryDto;
import com.hsk.app.progress.ProgressAnalyticsModels.ProgressAnalyticsResponse;
import com.hsk.app.progress.ProgressAnalyticsModels.ToneAccuracyDto;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Service orchestrating extended progress analytics queries for the active learner profile.
 */
@Service
public class ProgressAnalyticsService {

    /**
     * Minimum supported heatmap window in days.
     */
    public static final int MIN_DAYS = 30;

    /**
     * Default heatmap window in days.
     */
    public static final int DEFAULT_DAYS = 90;

    /**
     * Maximum supported heatmap window in days.
     */
    public static final int MAX_DAYS = 365;

    /**
     * JDBC repository providing profile-scoped analytics aggregations.
     */
    private final ProgressAnalyticsRepository repository;

    /**
     * Constructs the progress analytics service.
     *
     * @param repository progress analytics repository
     */
    public ProgressAnalyticsService(ProgressAnalyticsRepository repository) {
        this.repository = repository;
    }

    /**
     * Computes extended progress analytics for the active learner profile, clamping {@code days} to
     * {@code [30, 365]}.
     *
     * @param requestedDays requested heatmap window in days, or {@code null} for the 90-day default
     * @return complete {@link ProgressAnalyticsResponse} payload
     */
    public ProgressAnalyticsResponse getAnalytics(Integer requestedDays) {
        int days = clampDays(requestedDays);
        List<HeatmapDayDto> heatmap = repository.loadStudyHeatmap(days);
        List<DueForecastDayDto> dueForecast = repository.loadDueForecast();
        List<ToneAccuracyDto> toneMastery = repository.loadToneMastery();
        HandwritingMasteryDto handwritingMastery = repository.loadHandwritingMastery();
        List<MockExamHistoryDto> recentMockExams = repository.loadRecentMockExams();
        ExamReadinessDto examReadiness = repository.loadExamReadiness();

        return new ProgressAnalyticsResponse(
                days,
                heatmap,
                dueForecast,
                toneMastery,
                handwritingMastery,
                recentMockExams,
                examReadiness);
    }

    /**
     * Computes target-level exam readiness velocity and 5-axis skill radar metrics for the active
     * learner profile.
     *
     * @return {@link ExamReadinessDto} snapshot
     */
    public ExamReadinessDto getExamReadiness() {
        return repository.loadExamReadiness();
    }

    /**
     * Clamps a nullable heatmap day window into {@link #MIN_DAYS}..{@link #MAX_DAYS}.
     *
     * @param requestedDays nullable requested day count
     * @return bounded day count
     */
    private int clampDays(Integer requestedDays) {
        if (requestedDays == null) {
            return DEFAULT_DAYS;
        }
        return Math.clamp(requestedDays, MIN_DAYS, MAX_DAYS);
    }
}
