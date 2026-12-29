package org.fptn.vpn.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import org.fptn.vpn.R
import org.fptn.vpn.database.entity.ServerEntity
import org.fptn.vpn.ui.theme.LocalThemeColors
import org.fptn.vpn.utils.isTv
import androidx.compose.foundation.layout.height

@Composable
fun ServerDropdown(
    servers: List<ServerEntity>,
    selected: ServerEntity,
    onSelect: (ServerEntity) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showFavorite: Boolean = true,
    onFavoriteToggle: ((ServerEntity) -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val colors = LocalThemeColors.current
    val context = LocalContext.current
    val isTv = remember { context.isTv() }

    // Close menu instantly (no animation) when enabled becomes false
    LaunchedEffect(enabled) {
        if (!enabled) {
            expanded = false
        }
    }

    // Same stale-focus story as the dialogs (see ClearFocusAfterDialog): while the dropdown
    // popup is open it owns the window focus, and closing it on a phone with a hardware
    // keyboard would otherwise reveal the spinner's focus as a yellow highlight nobody
    // navigated to. TV skips the cleanup, so the focus wiring below is untouched.
    ClearFocusAfterDialog(dialogOpen = expanded)

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { anchorWidthPx = it.size.width }
                .background(colors.inputBackground, RoundedCornerShape(20.dp))
                .border(1.dp, colors.inputText.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                .tvFocusHighlight()
                .clickable(enabled = enabled) { expanded = true },
        ) {
            val selectedPing = servers.firstOrNull { it.id == selected.id }?.pingMs
                ?: selected.pingMs
            Box(modifier = Modifier.fillMaxWidth().padding(end = 28.dp)) {
                ServerRow(server = selected, pingValue = selectedPing, showFavorite = showFavorite, onFavoriteToggle = null)
            }
            Icon(
                painter = painterResource(R.drawable.ic_outline_arrow_forward_ios_16),
                contentDescription = null,
                tint = colors.inputText,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp)
                    .size(16.dp)
                    .rotate(if (expanded) 90f else -90f),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .width(with(density) { anchorWidthPx.toDp() })
                .heightIn(max = 400.dp),
            shape = RoundedCornerShape(20.dp),
            containerColor = colors.inputBackground,
        ) {
            CompositionLocalProvider(LocalDensity provides density) {
                // One FocusRequester per focusable area per row: focusProperties wires the D-pad
                // flow explicitly (see ServerRowFocusWiring) — the default search would drop
                // from a name into that row's star, since the star sits on the line below it.
                // Keyed on the list SIZE, not identity: live ping updates recreate the list, and
                // recreating the requesters would be pointless churn.
                val nameRequesters = remember(servers.size) { List(servers.size) { FocusRequester() } }
                val starRequesters = remember(servers.size, showFavorite) { List(servers.size) { FocusRequester() } }
                // TV: the popup's default initial focus is a race (window attach order, focus
                // restoration) and can land on a random row's star — OK would then toggle the
                // wrong row's favorite. Instead, on open, take focus straight to the currently
                // selected server's name (the touch behavior: the list opens on the selection;
                // the menu's vertical scroll brings the focused row into view). Retried over a
                // few frames until the popup window has attached. Keyed on Unit: relaunching on
                // servers changes would yank focus back mid-navigation.
                val selectedIdx = servers.indexOfFirst { it.id == selected.id }.takeIf { it >= 0 } ?: 0
                if (isTv) {
                    LaunchedEffect(Unit) {
                        repeat(5) {
                            withFrameNanos { }
                            if (runCatching { nameRequesters[selectedIdx].requestFocus() }.isSuccess) {
                                return@LaunchedEffect
                            }
                        }
                    }
                }
                servers.forEachIndexed { index, server ->
                    // Key on id only: keying on pingMs disposes and recreates the row whenever
                    // a ping arrives, which drops focus from the row being navigated (TV).
                    key(server.id) {
                        DropdownMenuItem(
                            // The item itself must not be focusable: on TV, D-pad focus has to
                            // reach the two sibling focusables inside the row (name area =
                            // select, star = favorite toggle); a focusable item would swallow
                            // the focus and make the star unreachable.
                            modifier = Modifier.focusProperties { canFocus = false },
                            text = {
                                ServerRow(
                                    server = server,
                                    pingValue = server.pingMs,
                                    showFavorite = showFavorite,
                                    onFavoriteToggle = onFavoriteToggle,
                                    onSelect = {
                                        onSelect(server)
                                        expanded = false
                                    },
                                    wiring = ServerRowFocusWiring(
                                        name = nameRequesters[index],
                                        nameUp = nameRequesters.getOrNull(index - 1),
                                        nameDown = nameRequesters.getOrNull(index + 1),
                                        star = if (showFavorite && !server.IsAuto()) starRequesters[index] else null,
                                    ),
                                )
                            },
                            onClick = {
                                onSelect(server)
                                expanded = false
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 2.dp, horizontal = 16.dp)
                        )
                    }
                }
            }
        }
    }
}