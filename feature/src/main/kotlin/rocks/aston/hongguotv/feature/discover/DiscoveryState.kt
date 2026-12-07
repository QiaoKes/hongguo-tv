package rocks.aston.hongguotv.feature.discover

import rocks.aston.hongguotv.core.model.*

/** App-owned rendering state; continuation values remain owned by the repository. */
data class CatalogUiState(
    val items: List<Drama> = emptyList(),
    val cursor: PageCursor? = null,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val failure: AppFailure? = null,
    val total: Long? = null,
    val hasLoaded: Boolean = false,
) {
    fun loaded(page: Page<Drama>, append: Boolean): CatalogUiState = copy(
        items = mergeCatalog(if (append) items else emptyList(), page.items),
        cursor = page.nextCursor,
        hasMore = page.hasMore,
        loading = false,
        loadingMore = false,
        failure = null,
        total = page.total,
        hasLoaded = true,
    )
}

internal fun mergeCatalog(previous: List<Drama>, incoming: List<Drama>): List<Drama> {
    val items = LinkedHashMap<String, Drama>()
    previous.forEach { items[it.seriesId] = it }
    incoming.filter { it.seriesId.isNotBlank() }.forEach { items[it.seriesId] = it }
    return items.values.toList()
}

/** Changing a category invalidates its dependent selectors; an explicit all-value stays present. */
internal fun selectCategory(query: CategoryQuery, row: FilterRow, option: FilterOption): CategoryQuery {
    val filters = query.filters.toMutableMap()
    if (row.type == "genre" || row.type == "category") {
        listOf("category_dim_theme", "category_dim_role", "category_dim_epoch").forEach(filters::remove)
    }
    filters[row.type] = option.id
    val path = if (row.type == "genre") when (option.id) { "comic_series" -> "/category/comic-drama"; "ai_series" -> "/category/ai-drama"; else -> "/category/real-drama" } else query.path
    return query.copy(path = path, filters = filters)
}

enum class RadarMetric { HEAT, FAVORITES, RATE }
internal fun radarGrowth(snapshot: RadarSnapshot?, kind: ContentKind, metric: RadarMetric): List<RadarGrowthItem> =
    snapshot?.growth?.items.orEmpty().filter { kind == ContentKind.ALL || it.kind == kind }.let { list ->
        when (metric) {
            RadarMetric.HEAT -> list.sortedWith(compareByDescending<RadarGrowthItem> { it.deltaHeat }.thenByDescending { it.heat })
            RadarMetric.FAVORITES -> list.sortedWith(compareByDescending<RadarGrowthItem> { it.deltaFavorites }.thenByDescending { it.favorites })
            RadarMetric.RATE -> list.sortedWith(compareByDescending<RadarGrowthItem> { it.heatRate }.thenByDescending { it.deltaHeat })
        }
    }

internal fun Throwable.discoveryFailure(): AppFailure = (this as? AppException)?.failure
    ?: AppFailure(FailureKind.NETWORK, "请求未完成，请重试。", retryable = true)
