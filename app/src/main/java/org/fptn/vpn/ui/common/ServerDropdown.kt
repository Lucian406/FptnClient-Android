package org.fptn.vpn.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.fptn.vpn.R
import org.fptn.vpn.database.entity.ServerEntity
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

    // Close menu instantly (no animation) when enabled becomes false
    LaunchedEffect(enabled) {
        if (!enabled) {
            expanded = false
        }
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { anchorWidthPx = it.size.width }
                .legacyDrawableBackground(
                    if (expanded) R.drawable.spinner_background_down else R.drawable.spinner_background_up,
                )
                .tvFocusHighlight()
                .clickable(enabled = enabled) { expanded = true },
        ) {
            val selectedPing = servers.firstOrNull { it.id == selected.id }?.pingMs
                ?: selected.pingMs
            ServerRow(server = selected, pingValue = selectedPing, showFavorite = showFavorite, onFavoriteToggle = null)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .width(with(density) { anchorWidthPx.toDp() })
                .heightIn(max = 400.dp),
            shape = RoundedCornerShape(20.dp),
            containerColor = Color.White,
        ) {
            CompositionLocalProvider(LocalDensity provides density) {
                // One FocusRequester per focusable area per row: focusProperties wires the D-pad
                // flow explicitly (see ServerRowFocusWiring) — the default search would drop
                // from a name into that row's star, since the star sits on the line below it.
                val nameRequesters = remember(servers) { List(servers.size) { FocusRequester() } }
                val starRequesters = remember(servers, showFavorite) { List(servers.size) { FocusRequester() } }
                servers.forEachIndexed { index, server ->
                    key(server.id, server.pingMs) {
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