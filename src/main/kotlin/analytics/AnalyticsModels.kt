package com.hse.analytics

import kotlinx.serialization.Serializable

@Serializable
data class AnalyticsSummaryResponse(
    val month: String,
    val boughtProductsCount: Int,
    val savedMoneyRub: Int,
    val percentChart: List<AnalyticsMetricResponse>,
    val countChart: List<AnalyticsMetricResponse>,
    val insights: AnalyticsInsightsResponse,
)

@Serializable
data class AnalyticsMetricResponse(
    val key: String,
    val label: String,
    val value: Int,
)

@Serializable
data class AnalyticsInsightsResponse(
    val oftenBought: AnalyticsInsightResponse,
    val favoriteCategory: AnalyticsInsightResponse,
    val familyFavoriteCategory: AnalyticsInsightResponse,
    val oftenSpoiled: AnalyticsInsightResponse,
    val purchaseChampion: AnalyticsChampionResponse,
)

@Serializable
data class AnalyticsInsightResponse(
    val title: String,
    val description: String,
    val iconKey: String,
)

@Serializable
data class AnalyticsChampionResponse(
    val userId: String,
    val displayName: String,
    val purchasesCount: Int,
)
