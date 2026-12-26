package be.verdonckit.zapper.ui.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.lifecycleScope
import be.verdonckit.zapper.data.LiveGuide
import be.verdonckit.zapper.ui.components.LivePreviewSetting
import be.verdonckit.zapper.ui.components.PreviewSource
import be.verdonckit.zapper.ui.components.hasTouchUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import be.verdonckit.zapper.graph
import kotlinx.coroutines.flow.map
import be.verdonckit.zapper.player.PlayerActivity
import be.verdonckit.zapper.ui.components.bleedHorizontal
import be.verdonckit.zapper.ui.components.BackToTop
import be.verdonckit.zapper.ui.components.CardBadge
import be.verdonckit.zapper.ui.components.ContentCard
import be.verdonckit.zapper.ui.components.requestFocusAfterLayout
import be.verdonckit.zapper.ui.theme.ZapperColors

/** Alle live-zenders van alle providers, als kaarten met het zenderlogo. OK = meteen live kijken. */
@Composable
fun LiveScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    // Populairste zenders eerst (volgorde in categories.json), ongeacht de provider.
    val channels by remember {
        graph.dao.liveChannels().map { list -> list.sortedBy { graph.categoryMapper.liveRank(it.title) } }
    }.collectAsStateWithLifecycle(emptyList())
    val plugins by graph.plugins.plugins.collectAsStateWithLifecycle()
    val schedule by graph.liveGuide.schedule.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val preview = remember { !context.hasTouchUi() && LivePreviewSetting.enabled(context) }
    val grid = rememberLazyGridState()
    val firstCard = remember { FocusRequester() }
    var firstFocused by remember { mutableStateOf(false) }

    BackToTop(
        atTop = { firstFocused || channels.isEmpty() },
        toTop = {
            grid.scrollToItem(0)
            firstCard.requestFocusAfterLayout()
        },
        onBackAtTop = onBack,
    )

    Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 56.dp, top = 32.dp)) {
        Text("Live tv", style = MaterialTheme.typography.displaySmall, color = Color.White)
        Spacer(Modifier.height(4.dp))
        Text(
            if (channels.isEmpty()) "Nog geen zenders. Log in bij je zenders via Instellingen." else "Kies een zender om live te kijken",
            style = MaterialTheme.typography.bodyLarge,
            color = ZapperColors.TextSecondary,
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            state = grid,
            contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 24.dp, bottom = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.bleedHorizontal(56.dp, 56.dp).fillMaxSize(),
        ) {
            itemsIndexed(channels, key = { _, ch -> ch.key }) { index, ch ->
                // Bijna zwart met een vleugje merkkleur: zenderlogo's (vaak in de merkkleur zelf) blijven leesbaar.
                val brand = plugins[ch.providerId]?.provider?.info?.brandColor
                    ?.let { lerp(Color(it), Color.Black, 0.82f) } ?: ZapperColors.Surface
                val program = LiveGuide.programAt(schedule[ch.key].orEmpty(), now)
                Column {
                    ContentCard(
                        title = ch.title,
                        // Beeld van het programma; anders de eigen zenderkaart (bv. Focus, WTV) of het logo op de merkkleur.
                        imageUrls = listOf(program?.imageUrl, ch.backdropUrl),
                        brandColor = brand,
                        logoUrl = ch.logoUrl,
                        providerLabel = null,
                        progress = program?.let { liveProgress(it, now) },
                        preview = ch.playableId?.takeIf { preview }?.let { PreviewSource(ch.providerId, it) },
                        badge = CardBadge("●  LIVE", ZapperColors.Accent),
                        onClick = {
                            ch.playableId?.let {
                                context.startActivity(PlayerActivity.intent(context, ch.providerId, it, ch.title, ch.key, ch.logoUrl))
                            }
                        },
                        onFocus = {},
                        width = 0.dp,
                        showTitle = false,
                        modifier = if (index == 0) {
                            Modifier.focusRequester(firstCard).onFocusChanged { firstFocused = it.isFocused }
                        } else {
                            Modifier
                        },
                    )
                    Text(
                        ch.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    val line = program?.let { p -> listOfNotNull(p.title, p.endMillis?.let { "tot ${clock(it)}" }).joinToString(" · ") }
                        ?: plugins[ch.providerId]?.name.orEmpty()
                    Text(
                        line,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ZapperColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    LifecycleResumeEffect(Unit) {
        val job = lifecycleScope.launch {
            while (true) {
                graph.liveGuide.refresh()
                now = System.currentTimeMillis()
                delay(30_000)
            }
        }
        onPauseOrDispose { job.cancel() }
    }

    LaunchedEffect(channels.isNotEmpty()) {
        if (channels.isNotEmpty()) firstCard.requestFocusAfterLayout()
    }
}
