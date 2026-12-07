package rocks.aston.hongguotv.feature.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatisticsRoute(viewModel: LibraryViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.statistics.collectAsStateWithLifecycle()
    val account by viewModel.accountState.collectAsStateWithLifecycle()
    var genres by remember { mutableStateOf(false) }
    var selectedDay by remember { mutableStateOf(LocalDate.now().toString()) }
    val layout = LocalTvLayout.current
    val compact = layout.viewportWidth in 761..1200 && LocalConfiguration.current.screenHeightDp <= 650
    val small = layout.viewportWidth <= 1200
    LaunchedEffect(viewModel, account.context) { viewModel.observeStatistics() }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = tvDp(34), end = tvDp(34), top = tvDp(12), bottom = tvDp(22)), verticalArrangement = Arrangement.spacedBy(tvDp(if (compact) 12 else 20))) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
            TvButton("‹", viewModel::back, Modifier.width(tvDp(42)), focusKey = "statistics:back")
            LibraryHeadingTitle(tvText("stats.title"))
            Spacer(Modifier.weight(1f))
            TvButton(tvText("stats.reset"), viewModel::requestResetStatistics, enabled = state.statistics != null)
        }
        state.failure?.let { TvError(it, viewModel::observeStatistics, Modifier.height(tvDp(160))) }
        if (state.loading) TvLoading(Modifier.height(tvDp(180)))
        state.statistics?.let { statistics ->
            val today = LocalDate.now()
            val summary = remember(statistics, today) { summarizeWatch(statistics.days, today) }
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
                listOf("stats.todayWatch" to summary.todayMs, "stats.weekWatch" to summary.weekMs, "stats.monthWatch" to summary.monthMs).forEach { (label, value) ->
                    Column(Modifier.weight(1f).background(if (label == "stats.todayWatch") Color(0xFF30232F) else Color(0xFF22232D), RoundedCornerShape(tvDp(12))).padding(horizontal = tvDp(if (small) 16 else 22), vertical = tvDp(if (compact) 12 else if (small) 15 else 19))) {
                        Text(tvText(label), color = Color(0xFFB9B9C4), fontSize = tvSp(if (small) 15 else 17))
                        Text(formatWatchTime(value), Modifier.padding(top = tvDp(if (compact) 6 else 10), bottom = tvDp(if (compact) 3 else 5)), fontSize = tvSp(if (compact) 22 else if (small) 23 else 30), fontWeight = FontWeight.Medium)
                        Text(if (label == "stats.todayWatch") shortDate(today) else tvText(if (label == "stats.weekWatch") "stats.weekToDate" else "stats.monthToDate"), color = Color(0xFFA9A9B3), fontSize = tvSp(if (small) 12 else 14))
                    }
                }
            }
            StatisticsPanel(compact, small) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tvText("stats.recent"), Modifier.weight(1f), fontSize = tvSp(if (small) 18 else 21), fontWeight = FontWeight.Medium)
                    summary.recent.firstOrNull { it.day == selectedDay }?.let { Text(shortDate(LocalDate.parse(it.day)) + " · " + formatWatchTime(it.durationMs), fontSize = tvSp(if (small) 12 else 14), color = Color(0xFFA9A9B3)) }
                }
                if (summary.recent.all { it.durationMs == 0L }) {
                    Column(Modifier.fillMaxWidth().height(tvDp(if (compact) 165 else if (small) 211 else 246)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(tvText("stats.emptyTitle"), fontSize = tvSp(if (compact) 16 else 18))
                    }
                } else {
                    StatisticsChart(summary.recent, selectedDay, { selectedDay = it }, compact, small)
                    Text(tvText("stats.sevenTotal", "time" to formatWatchTime(summary.recent.sumOf { it.durationMs })), Modifier.padding(top = tvDp(if (compact) 12 else 16)), fontSize = tvSp(if (compact) 12 else 14), color = Color(0xFFA9A9B3))
                }
            }
            val currentMonth = statistics.days.filter { it.day.startsWith(today.toString().take(7)) && it.day <= today.toString() }
            val values = if (genres) currentMonth.flatMap { it.byGenre.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
                else currentMonth.flatMap { it.byKind.entries }.groupBy({ it.key.name }, { it.value }).mapValues { it.value.sum() }
            val sorted = values.entries.filter { it.value > 0 }.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            StatisticsPanel(compact, small) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tvText("stats.preference"), Modifier.weight(1f), fontSize = tvSp(if (small) 18 else 21), fontWeight = FontWeight.Medium)
                    Text(tvText("stats.preferenceCount", "n" to sorted.size), fontSize = tvSp(if (small) 12 else 14), color = Color(0xFFA9A9B3))
                }
                Row(Modifier.widthIn(max = tvDp(360)).padding(vertical = tvDp(if (small) 13 else 17)), horizontalArrangement = Arrangement.spacedBy(tvDp(14))) {
                    TvButton(tvText("stats.types"), { genres = false }, Modifier.weight(1f), selected = !genres, focusKey = "statistics:types")
                    TvButton(tvText("stats.genres"), { genres = true }, Modifier.weight(1f), selected = genres, focusKey = "statistics:genres")
                }
                if (sorted.isEmpty()) Box(Modifier.fillMaxWidth().height(tvDp(if (compact) 100 else 137)), contentAlignment = Alignment.Center) { Text(tvText("stats.emptyPreference"), color = Color(0xFFA9A9B3), fontSize = tvSp(15)) }
                else {
                    val columns = if (!genres) 1 else if (layout.viewportWidth <= 760) 1 else if (small) 2 else 4
                    // All persisted categories stay reachable; no arbitrary top-N truncation.
                    Column(Modifier.heightIn(max = tvDp(if (LocalConfiguration.current.screenHeightDp <= 650) 204 else 320)).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(tvDp(16))) {
                        sorted.chunked(columns).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(24))) {
                                row.forEach { entry ->
                                    val index = sorted.indexOf(entry)
                                    PreferenceTrack(if (genres) if (entry.key == "unknown") tvText("stats.unknown") else tvContent(entry.key) else contentKindTitle(runCatching { ContentKind.valueOf(entry.key) }.getOrDefault(ContentKind.UNKNOWN)), entry.value, summary.monthMs, index, small, Modifier.weight(1f))
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }

        }
    }
    if (state.confirmReset) LibraryConfirmDialog(tvText("stats.resetTitle"), viewModel::dismissResetStatistics, viewModel::resetStatistics, tvText("stats.resetCopy"))
}

@Composable
private fun StatisticsPanel(compact: Boolean, small: Boolean, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().background(Color(0xFF1C1D26), RoundedCornerShape(tvDp(12))).padding(tvDp(if (compact) 14 else if (small) 16 else 20)), content = content)

@Composable
private fun StatisticsChart(days: List<WatchDay>, selected: String, select: (String) -> Unit, compact: Boolean, small: Boolean) {
    val graphicHeight = if (compact) 82 else if (small) 119 else 153
    val ceiling = maxOf(10, ceil((days.maxOfOrNull { it.durationMs } ?: 0L) / 60000.0 / 30).toInt() * 30)
    Text(tvText("stats.minuteUnit"), Modifier.padding(top = tvDp(12)), color = Color(0xFFA2A3B1), fontSize = tvSp(13))
    Row(Modifier.fillMaxWidth().padding(top = tvDp(16)).height(tvDp(if (compact) 125 else if (small) 164 else 202))) {
        Column(Modifier.width(tvDp(46)).height(tvDp(graphicHeight)).padding(end = tvDp(9)), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
            listOf(ceiling, (ceiling / 2f).roundToInt(), 0).forEach { Text(it.toString(), color = Color(0xFFA2A3B1), fontSize = tvSp(13)) }
        }
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().height(tvDp(graphicHeight)), verticalArrangement = Arrangement.SpaceBetween) { repeat(3) { Box(Modifier.fillMaxWidth().height(tvDp(1)).background(Color(0xFF32333F))) } }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(tvDp(6))) {
                days.forEach { day ->
                    val date = LocalDate.parse(day.day)
                    val description = day.day + " · " + formatWatchTime(day.durationMs)
                    val shape = RoundedCornerShape(tvDp(5))
                    Button({ select(day.day) }, Modifier.weight(1f).tvFocus("statistics:${day.day}") { select(day.day) }.semantics { contentDescription = description },
                        shape = ButtonDefaults.shape(shape), scale = ButtonDefaults.scale(focusedScale = 1f),
                        colors = ButtonDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
                        border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(tvDp(3), Color.White), shape = shape)), contentPadding = PaddingValues(0.dp)) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().height(tvDp(graphicHeight)), contentAlignment = Alignment.BottomCenter) {
                                val bar = (day.durationMs / 60000f / ceiling * graphicHeight).coerceIn(0f, graphicHeight.toFloat())
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (day.durationMs in 1..59999) "<1" else (day.durationMs / 60000).toString(), fontSize = tvSp(if (small) 11 else 12), color = if (selected == day.day) HongguoColors.Text else Color(0xFFB7B8C4))
                                    Box(Modifier.width(tvDp(25)).height(tvDp(bar.toInt())).background(if (selected == day.day) HongguoColors.Accent else Color(0xFF784151), RoundedCornerShape(topStart = tvDp(4), topEnd = tvDp(4))))
                                }
                            }
                            Text(if (date == LocalDate.now()) tvText("stats.today") else tvText("stats.weekday${date.dayOfWeek.value % 7}"), Modifier.padding(top = tvDp(8)), fontSize = tvSp(if (small) 12 else 14), color = if (selected == day.day) HongguoColors.Text else Color(0xFFB7B8C4))
                            Text(shortDate(date), Modifier.padding(top = tvDp(3)), color = Color(0xFF9697A5), fontSize = tvSp(if (small) 11 else 12))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceTrack(label: String, value: Long, total: Long, index: Int, small: Boolean, modifier: Modifier) {
    val percent = if (total > 0) (value * 100.0 / total).roundToInt() else 0
    val shape = RoundedCornerShape(tvDp(4))
    var focused by remember { mutableStateOf(false) }
    Column(modifier.tvFocus("statistics-preference:$label").onFocusChanged { focused = it.isFocused }.border(tvDp(3), if (focused) Color.White else Color.Transparent, shape).focusable().padding(tvDp(3))) {
            Row(Modifier.fillMaxWidth().padding(bottom = tvDp(7)), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, Modifier.weight(1f).padding(end = tvDp(10)), fontSize = tvSp(if (small) 14 else 16), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (percent < 1 && value > 0) "<1%" else "$percent%", color = Color(0xFFB7B8C4), fontSize = tvSp(if (small) 14 else 16))
            }
            Box(Modifier.fillMaxWidth().height(tvDp(6)).background(Color(0xFF343541), shape)) { Box(Modifier.fillMaxWidth((percent / 100f).coerceIn(.005f, 1f)).fillMaxHeight().background(HongguoColors.Accent.copy(alpha = if (index == 0) 1f else .65f), shape)) }
    }
}
@Composable private fun shortDate(date: LocalDate) = tvText("stats.shortDate", "month" to date.monthValue, "day" to date.dayOfMonth)
@Composable internal fun formatWatchTime(ms: Long): String {
    val minutes = ms.coerceAtLeast(0) / 60000
    return when { ms in 1..59999 -> tvText("stats.lessMinute"); minutes >= 60 -> tvText("stats.hoursMinutes", "h" to minutes / 60, "m" to minutes % 60); else -> tvText("stats.minutes", "n" to minutes) }
}
