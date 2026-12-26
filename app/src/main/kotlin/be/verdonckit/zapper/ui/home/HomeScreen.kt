package be.verdonckit.zapper.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import be.verdonckit.zapper.ui.components.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import be.verdonckit.zapper.data.ItemEntity
import be.verdonckit.zapper.graph
import be.verdonckit.zapper.player.PlayerActivity
import be.verdonckit.zapper.ui.components.BackToTop
import be.verdonckit.zapper.ui.components.CardBadge
import be.verdonckit.zapper.ui.components.LivePreviewSetting
import be.verdonckit.zapper.ui.components.OutlinedButton
import be.verdonckit.zapper.ui.components.PreviewSource
import be.verdonckit.zapper.ui.components.TrackedFocusRequester
import be.verdonckit.zapper.ui.components.enterFocus
import be.verdonckit.zapper.ui.components.focusRequester
import be.verdonckit.zapper.ui.components.isTouchDevice
import be.verdonckit.zapper.ui.components.touchClickable
import be.verdonckit.zapper.ui.components.ContentCard
import be.verdonckit.zapper.ui.components.DefaultScrollInside
import be.verdonckit.zapper.ui.components.PivotToTop
import be.verdonckit.zapper.ui.components.HeroBackdrop
import be.verdonckit.zapper.ui.components.HeroInfo
import be.verdonckit.zapper.ui.components.Sidebar
import be.verdonckit.zapper.ui.components.SidebarDestination
import be.verdonckit.zapper.ui.components.requestFocusAfterLayout
import be.verdonckit.zapper.ui.theme.ZapperColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(onOpen: (ItemEntity) -> Unit, onNavigate: (SidebarDestination) -> Unit) {
    val context = LocalContext.current
    val vm: HomeViewModel = viewModel { HomeViewModel(context.graph) }
    val state by vm.state.collectAsStateWithLifecycle()
    var focused by remember { mutableStateOf<Tile?>(null) }
    val firstCard = remember { TrackedFocusRequester() }
    val listState = rememberLazyListState()
    val firstRowState = rememberLazyListState()
    var firstCardFocused by remember { mutableStateOf(false) }
    var sidebarOpen by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Tile?>(null) }
    val message by vm.message.collectAsStateWithLifecycle()
    val compat by context.graph.plugins.compatibility.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val touch = isTouchDevice()

    // Per kaart een FocusRequester, zodat de focus na het sluiten van het menu terugkeert waar je was.
    // De eerste kaart bovenaan heeft [firstCard] en staat hier bewust niet in: "Verder kijken" kan
    // herschikken, en dan zou een andere kaart via deze map ook firstCard krijgen.
    val cardFocus = remember { HashMap<String, TrackedFocusRequester>() }
    // Per rij de kaart waar je stond.
    val lastInRow = remember { HashMap<String, TrackedFocusRequester>() }
    var lastFocusedCard by remember { mutableStateOf<TrackedFocusRequester?>(null) }

    fun closeSidebar() {
        sidebarOpen = false
        scope.launch {
            val target = (lastFocusedCard?.takeIf { it.isAttached } ?: firstCard).requester
            target.requestFocusAfterLayout()
        }
    }

    // Terug: eerst naar de eerste kaart bovenaan; staat die al in focus, dan opent het menu (app sluit nooit).
    BackToTop(
        // Tablet: geen focus nodig, enkel de scrollstand telt (focus op de knop zou het hoofdbeeld wegduwen).
        atTop = { firstCardFocused || state.rows.isEmpty() || (touch && !listState.canScrollBackward) },
        toTop = {
            listState.scrollToItem(0)
            firstRowState.scrollToItem(0)
            lastInRow.clear()
            if (!touch) firstCard.requester.requestFocusAfterLayout { firstCardFocused }
        },
        onBackAtTop = { sidebarOpen = true },
    )

    // Focus op de knoppen bovenaan (of nog nergens): het uitgelichte voorstel. Anders de kaart met de focus,
    // in de versie van nu (een live-kaart verandert met het programma).
    val spotlight = state.spotlight
    val hero = focused?.let { f -> state.rows.firstNotNullOfOrNull { row -> row.tiles.firstOrNull { it.id == f.id } } ?: f }
        ?: spotlight ?: state.rows.firstOrNull()?.tiles?.firstOrNull()
    val previews = remember { mutableStateOf(!touch && LivePreviewSetting.enabled(context)) }

    fun play(target: PlayTarget) = context.startActivity(
        PlayerActivity.intent(context, target.providerId, target.playableId, target.title, target.itemKey, target.imageUrl),
    )

    fun activate(tile: Tile) {
        // Ook "Verder kijken" opent eerst het programma (met de volgende aflevering klaar);
        // enkel als het programma niet in de index zit, spelen we meteen af.
        val play = tile.play
        when {
            tile.item != null -> onOpen(tile.item)
            play != null -> play(play)
        }
    }

    Box(Modifier.fillMaxSize()) {
        HeroBackdrop(
            hero?.backdropUrls.orEmpty(),
            state.brandColor(hero?.providerId),
            // Tablet: het hoofdbeeld scrolt mee weg (zoals Netflix); op TV staat het vast.
            modifier = if (!touch) Modifier else Modifier.graphicsLayer {
                alpha = if (listState.firstVisibleItemIndex > 0) 0f
                else (1f - listState.firstVisibleItemScrollOffset / 700f).coerceIn(0f, 1f)
            },
        )

        @Composable
        fun HeroBlock(modifier: Modifier) {
            if (hero == null) return
            HeroInfo(
                title = hero.title,
                logoUrl = hero.logoUrl,
                description = hero.description,
                providerLabel = state.providerNames[hero.providerId],
                // Vaste hoogte (rijen springen niet bij elke focuswissel), maar zonder lege band eronder.
                modifier = modifier.padding(start = 56.dp, top = 12.dp, bottom = 8.dp).height(184.dp),
                descriptionLines = if (hero.reason != null) 1 else 2,
                reason = hero.reason,
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                // ◀ op de linkerrand (niets meer links om naartoe te gaan): menu openen.
                .onPreviewKeyEvent { e ->
                    if (sidebarOpen || e.type != KeyEventType.KeyDown || e.key != Key.DirectionLeft) return@onPreviewKeyEvent false
                    if (!focusManager.moveFocus(FocusDirection.Left)) sidebarOpen = true
                    true
                },
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 56.dp, end = 56.dp, top = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("ZAPPER", style = MaterialTheme.typography.headlineSmall, color = ZapperColors.Accent)
                if (compat?.updateRequired == true) {
                    // Verplichte app-update: plugins vragen een nieuwere plugin-API (details en knop in Instellingen).
                    Text(
                        "⚠  App-update verplicht · zie Instellingen",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.Black,
                        modifier = Modifier
                            .padding(start = 20.dp)
                            .background(ZapperColors.Warning, RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (touch) "☰  menu" else "◀  menu",
                    style = if (touch) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
                    color = ZapperColors.TextSecondary,
                    // Tablet: tikken opent het menu (op TV opent ◀ op de linkerrand het).
                    modifier = Modifier
                        .touchClickable { sidebarOpen = true }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }

            if (!touch) HeroBlock(Modifier)

            if (!state.loading && state.rows.isEmpty()) {
                EmptyState { onNavigate(SidebarDestination.SETTINGS) }
            }

            PivotToTop(leading = 48.dp) { defaultScroll ->
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (touch && hero != null) {
                    // Tablet: hoofdbeeld als eerste item; tik opent het programma.
                    item(key = "hero") { HeroBlock(Modifier.touchClickable { activate(hero) }) }
                }
                if (spotlight != null) {
                    item(key = "spotlight") {
                        SpotlightButtons(
                            tile = spotlight,
                            first = Modifier
                                .focusRequester(firstCard)
                                .onFocusChanged { firstCardFocused = it.isFocused },
                            onFocus = { focused = null; lastFocusedCard = firstCard },
                            onPlay = ::play,
                            onOpen = onOpen,
                        )
                    }
                }
                itemsIndexed(state.rows, key = { _, row -> row.id }) { rowIndex, row ->
                    val ownRowState = rememberLazyListState()
                    Column {
                        Row(Modifier.padding(start = 56.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
                            Text(row.title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
                            if (row.id == "continue" && row.tiles.any { it.removable }) {
                                Text(
                                    if (touch) "   houd ingedrukt om te verwijderen" else "   houd OK ingedrukt om te verwijderen",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ZapperColors.TextSecondary,
                                    modifier = Modifier.padding(bottom = 3.dp),
                                )
                            }
                        }
                        // ▲/▼ naar deze rij: terug naar de kaart waar je in deze rij stond, de eerste keer
                        // naar de eerste kaart (niet de kaart die toevallig het dichtst bij staat).
                        val isTopRow = rowIndex == 0 && spotlight == null
                        val rowFirst = if (isTopRow) firstCard
                        else cardFocus.getOrPut("${row.id}/${row.tiles.first().id}") { TrackedFocusRequester() }
                        DefaultScrollInside(defaultScroll) {
                        LazyRow(
                            state = if (rowIndex == 0) firstRowState else ownRowState,
                            contentPadding = PaddingValues(horizontal = 56.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            // Enkel een kaart die er echt is (weggescrold of net vervangen = crash).
                            modifier = Modifier.enterFocus { (lastInRow[row.id]?.takeIf { it.isAttached } ?: rowFirst).orDefault() },
                        ) {
                            items(row.tiles, key = { it.id }) { tile ->
                                val isFirst = isTopRow && tile.id == row.tiles.first().id
                                val cardKey = "${row.id}/${tile.id}"
                                val requester = if (isFirst) firstCard else cardFocus.getOrPut(cardKey) { TrackedFocusRequester() }
                                ContentCard(
                                    title = tile.title,
                                    imageUrls = tile.imageUrls,
                                    brandColor = state.brandColor(tile.providerId),
                                    logoUrl = tile.logoUrl,
                                    providerLabel = tile.label ?: state.providerNames[tile.providerId],
                                    progress = tile.progress,
                                    badge = if (tile.live) CardBadge("●  LIVE", ZapperColors.Accent) else null,
                                    preview = tile.play?.takeIf { tile.live && previews.value }?.let { PreviewSource(it.providerId, it.playableId) },
                                    onClick = { activate(tile) },
                                    onFocus = { focused = tile; lastFocusedCard = requester; lastInRow[row.id] = requester },
                                    onLongClick = if (row.id == "continue" && tile.removable) ({ menuFor = tile }) else null,
                                    modifier = Modifier
                                        .focusRequester(requester)
                                        .then(if (isFirst) Modifier.onFocusChanged { firstCardFocused = it.isFocused } else Modifier),
                                )
                            }
                        }
                        }
                    }
                }
                if (state.rows.isNotEmpty()) {
                    item(key = "all") {
                        OutlinedButton(
                            onClick = { onNavigate(SidebarDestination.SEARCH) },
                            modifier = Modifier.padding(start = 56.dp, top = 8.dp),
                        ) { Text("Alle categorieën  →") }
                    }
                }
            }
            }
        }

        message?.let { msg ->
            Text(
                msg,
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 32.dp)
                    .background(Color(0xE6202020), RoundedCornerShape(8.dp))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            )
            LaunchedEffect(msg) {
                kotlinx.coroutines.delay(5_000)
                vm.clearMessage()
            }
        }

        menuFor?.let { tile ->
            ContinueMenu(
                tile = tile,
                onOpenProgram = tile.item?.let { item -> { menuFor = null; onOpen(item) } },
                onRemove = {
                    menuFor = null
                    vm.removeFromContinue(tile)
                    // Focus terug naar het begin van de rij; de kaart zelf verdwijnt.
                    scope.launch { firstCard.requester.requestFocusAfterLayout() }
                },
                onDismiss = { menuFor = null },
            )
        }

        Sidebar(
            open = sidebarOpen,
            current = SidebarDestination.HOME,
            onSelect = { dest ->
                if (dest == SidebarDestination.HOME) closeSidebar() else { sidebarOpen = false; onNavigate(dest) }
            },
            onClose = ::closeSidebar,
        )
    }

    LifecycleResumeEffect(Unit) {
        vm.refreshContinue()
        previews.value = !touch && LivePreviewSetting.enabled(context)
        val guide = lifecycleScope.launch { vm.keepGuideFresh() }
        onPauseOrDispose { guide.cancel() }
    }

    LaunchedEffect(state.rows.isNotEmpty()) {
        if (state.rows.isNotEmpty() && !touch) runCatching { firstCard.requester.requestFocus() }
    }
}

/**
 * Knoppen bij het uitgelichte voorstel in het hoofdbeeld. Meteen afspelen enkel voor live en voor de aflevering
 * die na live kijken klaarstaat; anders eerst het programma, dat de juiste volgende aflevering kent (de lijst
 * van het platform kan een oude, half bekeken aflevering bevatten).
 */
@Composable
private fun SpotlightButtons(
    tile: Tile,
    first: Modifier,
    onFocus: () -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onOpen: (ItemEntity) -> Unit,
) {
    val item = tile.item
    val play = tile.play?.takeIf { tile.live || tile.liveWatchId != null || item == null }
    val track = Modifier.onFocusChanged { if (it.isFocused) onFocus() }
    Row(Modifier.padding(start = 56.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        // Altijd dezelfde eerste knop: wisselt het voorstel net na het openen, dan blijft de focus staan.
        Button(
            onClick = { if (play != null) onPlay(play) else item?.let(onOpen) },
            modifier = first.then(track),
        ) {
            Text(
                when {
                    tile.live -> "▶  Kijk live"
                    play != null -> "▶  Afspelen"
                    tile.play != null -> "▶  Verder kijken"
                    else -> "Bekijk"
                },
            )
        }
        if (play != null && item != null) OutlinedButton(onClick = { onOpen(item) }, modifier = track) { Text("Meer info") }
    }
}

@Composable
private fun EmptyState(onSettings: () -> Unit) {
    Column(Modifier.padding(56.dp)) {
        Text(
            "Nog geen inhoud. Log in bij je zenders via Instellingen; de catalogus wordt daarna automatisch opgebouwd.",
            style = MaterialTheme.typography.bodyLarge,
            color = ZapperColors.TextSecondary,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onSettings) { Text("Naar instellingen") }
    }
}

private fun HomeState.brandColor(providerId: String?): Color =
    providerId?.let { providerColors[it] }?.let { Color(it) } ?: ZapperColors.Surface
