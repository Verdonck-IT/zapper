package be.verdonckit.zapper.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import be.verdonckit.zapper.api.LiveProgram
import be.verdonckit.zapper.data.ItemEntity
import be.verdonckit.zapper.data.LiveGuide
import be.verdonckit.zapper.ui.components.requestFocusAfterLayout
import be.verdonckit.zapper.ui.components.touchClickable
import be.verdonckit.zapper.ui.live.clock
import be.verdonckit.zapper.ui.live.liveProgress
import be.verdonckit.zapper.ui.theme.ZapperColors
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/** Tv-gids over de livestream (die loopt door): per zender nu, straks en daarna. OK zapt, terug sluit. */
@Composable
fun LiveGuideOverlay(
    channels: List<ItemEntity>,
    schedule: Map<String, List<LiveProgram>>,
    currentKey: String?,
    onZap: (ItemEntity) -> Unit,
    onClose: () -> Unit,
) {
    val currentIndex = channels.indexOfFirst { it.key == currentKey }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 1).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    BackHandler(onBack = onClose)
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = System.currentTimeMillis() } }
    LaunchedEffect(channels.isNotEmpty()) { if (channels.isNotEmpty()) focus.requestFocusAfterLayout() }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .fillMaxHeight(0.62f)
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.14f to Color(0xE6101010), 1f to Color(0xF5101010)))
                .padding(top = 36.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 56.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Tv-gids", style = MaterialTheme.typography.headlineSmall, color = Color.White, modifier = Modifier.weight(1f))
                Text(clock(now), style = MaterialTheme.typography.titleMedium, color = ZapperColors.TextSecondary)
            }
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(channels, key = { it.key }) { ch ->
                    val (current, next) = LiveGuide.currentAndNext(schedule[ch.key].orEmpty(), now)
                    val playing = ch.key == currentKey
                    val select = { if (playing) onClose() else onZap(ch) }
                    Surface(
                        onClick = select,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = Color(0x1FFFFFFF), contentColor = Color.White,
                            focusedContainerColor = Color.White, focusedContentColor = Color.Black,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .touchClickable(onClick = select)
                            .then(if (channels[currentIndex].key == ch.key) Modifier.focusRequester(focus) else Modifier),
                    ) {
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            // Zenderlogo's zijn gemaakt voor een donkere achtergrond, ook als de rij wit oplicht.
                            Box(
                                Modifier.width(132.dp).fillMaxHeight().background(Color(0xFF181818)).padding(horizontal = 14.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (ch.logoUrl != null) {
                                    AsyncImage(ch.logoUrl, contentDescription = ch.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                } else {
                                    Text(ch.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 2)
                                }
                            }
                            GuideCell(
                                title = current?.title ?: "Geen programma-info",
                                label = when {
                                    current == null -> ch.title
                                    current.endMillis != null -> "Nu · tot ${clock(current.endMillis!!)}"
                                    else -> "Nu"
                                } + if (playing) "  ·  je kijkt" else "",
                                progress = current?.let { liveProgress(it, now) },
                                modifier = Modifier.weight(1.5f),
                            )
                            for (i in 0..1) {
                                val p = next.getOrNull(i)
                                GuideCell(p?.title.orEmpty(), p?.startMillis?.let(::clock).orEmpty(), null, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideCell(title: String, label: String, progress: Float?, modifier: Modifier) {
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (progress != null) {
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).background(Color(0x66808080))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(ZapperColors.Accent))
            }
        }
    }
}
