package net.devemperor.symbolon.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.devemperor.symbolon.AppModel
import net.devemperor.symbolon.PcLink
import net.devemperor.symbolon.R
import net.devemperor.symbolon.Screen
import net.devemperor.symbolon.UiState
import net.devemperor.symbolon.features.DeckPage
import net.devemperor.symbolon.features.PcCommand
import net.devemperor.symbolon.net.LinkState

/** The deck as large as the screen allows, to lie next to the keyboard. */
@Composable
fun DeckScreen(model: AppModel, state: UiState) {
    val links by model.hub.links.collectAsStateWithLifecycle()
    val link = links.find { it.id == state.pc?.id } ?: return
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Deck(model, state, link, Modifier.fillMaxSize()) { IconAction(R.drawable.ic_back, stringResource(R.string.back), onClick = model::back) }
    }
}

/** All pages of the deck, one beside the other. [first] stands in front of their names. */
@Composable
fun Deck(model: AppModel, state: UiState, link: PcLink, modifier: Modifier = Modifier, first: @Composable () -> Unit = {}) {
    val control = model.hub.pcControl
    val all by control.commands.collectAsStateWithLifecycle()
    val names by control.pages.collectAsStateWithLifecycle()
    val buttons = all[link.id] ?: control.remembered(link.id)
    val pages = names[link.id].orEmpty().ifEmpty { listOf(DeckPage("", "")) }
    val there = state.link == LinkState.CONNECTED || link.connected
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val press = rememberDeckPress(model, link, Screen.DECK_OUTPUT, open = false)
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            first()
            if (pages.size < 2) Text(stringResource(R.string.commands), Modifier.padding(start = 6.dp), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            else Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                pages.forEachIndexed { index, page ->
                    val on = pager.currentPage == index
                    Box(Modifier.height(48.dp).press(RoundedCornerShape(14.dp)) { scope.launch { pager.animateScrollToPage(index) } }.semantics { selected = on }.padding(horizontal = 13.dp), Alignment.Center) {
                        Text(page.name, color = if (on) colours.text else colours.dim, fontSize = if (on) 19.sp else 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
        if (!there) Hint(stringResource(R.string.not_connected), Modifier.padding(horizontal = 18.dp, vertical = 4.dp))
        HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), beyondViewportPageCount = 1, key = { pages[it].id }) { index ->
            // what belongs to no page is on the first one
            val mine = buttons.filter { it.page == pages[index].id || index == 0 && pages.none { page -> page.id == it.page } }
            if (mine.isEmpty()) Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { Empty(R.drawable.ic_deck, stringResource(R.string.deck_none), stringResource(R.string.commands_none)) }
            else BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = ((maxWidth - 24.dp) / 112.dp).toInt().coerceIn(3, 9)
                val lines = (mine.size + columns - 1) / columns
                // a few buttons fill the screen, many of them scroll
                val height = ((maxHeight - 20.dp - 8.dp * (lines - 1)) / lines).coerceIn(94.dp, 150.dp)
                LazyVerticalGrid(
                    GridCells.Fixed(columns), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(mine, { it.id }) { button -> DeckKey(model, link, button, there, Modifier.height(height), 30.dp) { press(button) } }
                }
            }
        }
    }
}

/** One button. It is filled with its colour while it is switched on, and says for a moment how a command has ended. */
@Composable
fun DeckKey(model: AppModel, link: PcLink, button: PcCommand, enabled: Boolean, modifier: Modifier = Modifier, icon: Dp = 24.dp, onClick: () -> Unit) {
    val control = model.hub.pcControl
    val lit by control.lit.collectAsStateWithLifecycle()
    val run by control.run.collectAsStateWithLifecycle()
    val on = button.id in lit[link.id].orEmpty()
    val mine = run?.takeIf { it.command == button.id }
    var fresh by remember(button.id) { mutableLongStateOf(0) }
    LaunchedEffect(mine?.code) {
        // only what ends while somebody looks, not what has ended long ago
        if (mine?.code == null) return@LaunchedEffect
        fresh = if (control.news(button) != null) 1 else 0
        delay(4000)
        fresh = 0
    }
    val hue = colours.pen(button.hue)
    val plate = colours.penPlate(button.hue)
    val ground by animateColorAsState(if (on) hue else plate, label = "deck")
    val sign = if (mine != null && mine.code == null) R.drawable.ic_sync else if (mine != null && fresh > 0) (if (mine.code == 0) R.drawable.ic_check else R.drawable.ic_warning) else null
    val pictures by control.pictures.collectAsStateWithLifecycle()
    val picture = pictures[button.picture]
    Column(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).press(RoundedCornerShape(20.dp), enabled, onClick = onClick).background(ground).padding(13.dp).semantics { if (on) selected = true },
        Arrangement.SpaceBetween,
    ) {
        // a picture may be a little larger than a line drawing, and the row stays as high as with one
        if (sign == null && picture != null) Image(picture.asImageBitmap(), null, Modifier.size(icon + 6.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Fit)
        else Box(Modifier.height(if (button.picture.isEmpty()) icon else icon + 6.dp), Alignment.CenterStart) { Ic(sign ?: iconOf(button.icon), null, size = icon, tint = if (on) plate else hue) }
        Text(
            button.name, Modifier.heightIn(min = 18.dp).padding(top = 8.dp), color = if (on) plate else colours.text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * What a tap does, with the question before it if the PC wants one. A command that says something opens the page [output] at
 * once ([open]), or only when it is tapped again while it runs or after it has failed.
 */
@Composable
fun rememberDeckPress(model: AppModel, link: PcLink, output: Screen, open: Boolean): (PcCommand) -> Unit {
    val control = model.hub.pcControl
    val view = LocalView.current
    var asking by remember { mutableStateOf<PcCommand?>(null) }
    fun start(button: PcCommand) {
        control.start(link, button)
        if (open && button.speaks) model.show(output)
    }
    // tapped on the home screen of the phone
    val asked by control.asked.collectAsStateWithLifecycle()
    val all by control.commands.collectAsStateWithLifecycle()
    LaunchedEffect(asked, all) {
        asking = all[link.id].orEmpty().find { it.id == asked } ?: return@LaunchedEffect
        control.asked.value = null
    }
    asking?.let { button -> Question(stringResource(R.string.command_ask, button.name), null, stringResource(R.string.command_run), { asking = null }) { start(button) } }
    return { button ->
        if (model.hub.settings.value.haptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        val news = control.news(button)
        if (news != null && news.code != 0) model.show(output) else if (button.ask) asking = button else start(button)
    }
}
