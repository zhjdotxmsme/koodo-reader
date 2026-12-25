package com.koodoreader.reader.shell.stats

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.koodoreader.reader.R
import com.koodoreader.reader.shell.LibraryPrefs
import com.koodoreader.reader.shell.ShellDataHub
import com.koodoreader.reader.shell.StatsPrefs
import com.koodoreader.reader.shell.org.BookOrgStore
import com.koodoreader.reader.shell.t
import com.koodoreader.reader.shell.ui.Reed
import com.koodoreader.reader.shell.ui.ReedBackBar
import com.koodoreader.reader.shell.ui.ReedCard
import com.koodoreader.reader.shell.ui.ReedIconButton
import com.koodoreader.reader.shell.ui.ReedSegmented
import com.koodoreader.reader.shell.ui.formatCompactCount

@Composable
fun AchievementsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val hub = remember(context) { ShellDataHub.get(app) }
    val statsPrefs = remember(context) { StatsPrefs(context) }
    val statsViewPrefs = remember(context) { StatsViewPrefs.get(context) }
    val orgStore = remember(context) { BookOrgStore.get(context) }

    val books by hub.books.collectAsStateWithLifecycle()
    val sessions by hub.sessions.collectAsStateWithLifecycle()
    val manualEntries by hub.manualEntries.collectAsStateWithLifecycle()
    val annotations by hub.annotations.collectAsStateWithLifecycle()
    val words by hub.words.collectAsStateWithLifecycle()
    val progressFractions by hub.progressFractions.collectAsStateWithLifecycle()
    val orgSnapshot by orgStore.snapshot.collectAsStateWithLifecycle()

    val resumeTick = statsRememberResumeTick()
    LaunchedEffect(Unit) { hub.refresh() }

    val libraryPrefs = remember(context) { LibraryPrefs(context) }
    val trashedKeys = remember(libraryPrefs, resumeTick) { libraryPrefs.trashed() }
    val goals = remember(statsPrefs, resumeTick) { statsPrefs.loadGoals() }
    val minSec by statsViewPrefs.minSessionSeconds.collectAsStateWithLifecycle()
    val today = remember(resumeTick) { statsLocalTodayIso() }

    val hiddenBookKeys = remember(books, trashedKeys) {
        books.filter { it.key in trashedKeys || it.isPrivate }.map { it.key }.toSet() + trashedKeys
    }

    val badges = remember(
        books, hiddenBookKeys, sessions, manualEntries, annotations, words,
        progressFractions, orgSnapshot, goals, today, minSec,
    ) {
        AchievementsLogic.compute(
            buildStatsBadgeInput(
                books = books,
                hiddenBookKeys = hiddenBookKeys,
                sessions = sessions,
                manualEntries = manualEntries,
                annotations = annotations,
                savedWordsCount = countVisibleSavedWords(words, hiddenBookKeys),
                progressFractions = progressFractions,
                orgSnapshot = orgSnapshot,
                goals = goals,
                todayEpochDay = today.epochDay,
                minSessionSeconds = minSec.toLong(),
            ),
        )
    }

    var filterIndex by rememberSaveable { mutableStateOf(0) }

    val unlockedBadges = badges.filter { it.unlocked }
    val unlockedCount = unlockedBadges.size
    val totalCount = badges.size
    val previewBadges = run {
        val first = unlockedBadges.take(4)
        val rest = badges.filter { !it.unlocked }.take(4 - first.size)
        first + rest
    }

    val chooserTitle = t("Share")
    val shareHeader = t("Reading Achievements") + ": $unlockedCount / $totalCount"
    val lblAchieved = t("Achieved")
    val lblLocked = t("Not unlocked")
    val shareCleanLines = badges.map { b ->
        val stateLabel = if (b.unlocked) lblAchieved else lblLocked
        val mark = if (b.unlocked) "✓ " else "· "
        "$mark${t(b.nameKey)} — $stateLabel"
    }

    Column(modifier = modifier.fillMaxSize().background(Reed.pageBg)) {
        ReedBackBar(
            title = t("Reading Achievements"),
            onBack = onBack,
            actions = {
                ReedIconButton(
                    resId = R.drawable.ic_r_share,
                    onClick = {
                        val text = buildString {
                            append(shareHeader).append('\n')
                            shareCleanLines.forEach { append(it).append('\n') }
                        }
                        statsShareText(context, text, chooserTitle)
                    },
                )
            },
        )

        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "badge-summary") {
                ReedCard {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = unlockedCount.toString(),
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                color = Reed.primaryText,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = t("Badges unit"),
                                fontSize = 17.sp,
                                color = Reed.primaryText,
                                modifier = Modifier.padding(bottom = 5.dp),
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = t("Total {n} badges").replace("{n}", totalCount.toString()),
                                fontSize = 14.sp,
                                color = Reed.secondaryText,
                                modifier = Modifier.padding(bottom = 5.dp),
                            )
                        }

                        Spacer(Modifier.height(18.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            previewBadges.forEach { b ->
                                Column(
                                    modifier = Modifier.weight(1f).alpha(if (b.unlocked) 1f else 0.65f),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    StatsHexagonBadge(
                                        iconRes = statsBadgeIconRes(b.iconName),
                                        unlocked = b.unlocked,
                                        modifier = Modifier.size(width = 62.dp, height = 68.dp),
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = t(b.nameKey),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Reed.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = if (b.unlocked) lblAchieved else lblLocked,
                                        fontSize = 11.sp,
                                        color = if (b.unlocked) Reed.primary else Reed.secondaryText,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "badge-filter") {
                ReedSegmented(
                    options = listOf(t("All"), t("Earned"), t("Not earned")),
                    selectedIndex = filterIndex,
                    onSelect = { filterIndex = it },
                )
            }

            AchievementsLogic.groupOrder().forEach { groupKey ->
                val groupAll = badges.filter { it.groupLabelKey == groupKey }
                val groupFiltered = groupAll.filter { b ->
                    when (filterIndex) {
                        1 -> b.unlocked
                        2 -> !b.unlocked
                        else -> true
                    }
                }
                val unlockedInGroup = groupAll.count { it.unlocked }

                item(key = "group-$groupKey") {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = t(groupKey),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Reed.primaryText,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "$unlockedInGroup / ${groupAll.size}",
                                fontSize = 14.sp,
                                color = Reed.secondaryText,
                            )
                        }

                        ReedCard {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                if (groupFiltered.isEmpty()) {
                                    StatsEmptyHint(t("No badges in this filter"))
                                } else {
                                    groupFiltered.chunked(4).forEach { rowBadges ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            rowBadges.forEach { b ->
                                                BadgeGridCell(
                                                    badge = b,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            repeat(4 - rowBadges.size) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgeGridCell(badge: BadgeProgress, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.alpha(if (badge.unlocked) 1f else 0.6f),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StatsHexagonBadge(
            iconRes = statsBadgeIconRes(badge.iconName),
            unlocked = badge.unlocked,
            modifier = Modifier.size(width = 56.dp, height = 62.dp),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = t(badge.nameKey),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = Reed.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(2.dp))
        val progressText = when (badge.unit) {
            "h" -> t("{cur}/{target} hours")
                .replace("{cur}", badge.current.toString())
                .replace("{target}", badge.target.toString())
            "w" -> formatCompactCount(badge.current) + "/" + formatCompactCount(badge.target)
            else -> "${badge.current}/${badge.target}"
        }
        Text(
            text = progressText,
            fontSize = 11.sp,
            color = Reed.secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
