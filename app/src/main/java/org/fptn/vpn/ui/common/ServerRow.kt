package org.fptn.vpn.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fptn.vpn.R
import org.fptn.vpn.database.entity.ServerEntity
import org.fptn.vpn.ui.theme.LocalThemeColors
import org.fptn.vpn.utils.CountryFlags

/**
 * D-pad wiring for one dropdown row, built by [ServerDropdown]. The default directional focus
 * search would drop from a row's NAME into that row's star (the star sits on the second line,
 * directly below the name), so the flow is wired explicitly: DOWN/UP walk the NAME column only,
 * LEFT steps into the row's star, RIGHT returns to the name, and DOWN on a star continues with
 * the NEXT row's name. [star] is null for rows without one (Auto, favorites disabled).
 */
data class ServerRowFocusWiring(
    val name: FocusRequester,
    val nameUp: FocusRequester?,
    val nameDown: FocusRequester?,
    val star: FocusRequester?,
)

/**
 * Compose port of `ServerEntityAdapter`'s row (`home_list_recycler_server_item.xml`): a real
 * server gets a flag emoji, name, an optional censored icon, and (once pinged) a ping line below
 * (colored emoji + "Nms", "---  ---  ---" for unreachable) — two lines tall. The "Auto"
 * pseudo-server has no second line and uses the same compact logo and label sizing as a real
 * server's first line.
 *
 * `onSelect` and `onFavoriteToggle` turn parts of the row into independent focusables: on TV the
 * D-pad must reach BOTH the name area (select) and the star (favorite toggle), so they are kept
 * as sibling focusables — a focusable nested inside another focusable is unreachable there.
 */
@Composable
fun ServerRow(
    server: ServerEntity,
    pingValue: Long,
    modifier: Modifier = Modifier,
    showFavorite: Boolean = true,
    onFavoriteToggle: ((ServerEntity) -> Unit)? = null,
    onSelect: (() -> Unit)? = null,
    wiring: ServerRowFocusWiring? = null,
) {
    // Force LTR for the whole composable to prevent emoji/text overlap in RTL languages
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
        val colors = LocalThemeColors.current
        val showFlags = CountryFlagsState.showFlags
        val flag = if (server.IsAuto()) {
            null
        } else if (showFlags) {
            CountryFlags.getCountryFlagByCountryCode(server.countryCode)
        } else {
            null
        }
        val hasFlag = !flag.isNullOrEmpty()
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (server.IsAuto()) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .tvFocusHighlight(cornerRadius = 12.dp)
                            .nameFocusWiring(wiring)
                            .then(if (onSelect != null) Modifier.clickable { onSelect() } else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.size(width = 32.dp, height = 38.dp), contentAlignment = Alignment.Center) {
                            Image(
                                painter = painterResource(R.drawable.ic_logo),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(colors.inputText),
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        Text(
                            text = server.name,
                            color = colors.inputText,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 5.dp),
                        )
                    }
                    return@Row
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .then(if (showFlags) Modifier.heightIn(min = 38.dp) else Modifier)
                        .tvFocusHighlight(cornerRadius = 12.dp)
                        .nameFocusWiring(wiring)
                        .then(if (onSelect != null) Modifier.clickable { onSelect() } else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasFlag) {
                        Box(modifier = Modifier.size(width = 32.dp, height = 38.dp), contentAlignment = Alignment.Center) {
                            Text(text = flag, fontSize = 20.sp, textAlign = TextAlign.Center)
                        }
                    }
                    Text(
                        text = server.name,
                        color = colors.inputText,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 5.dp),
                    )
                    if (server.isCensured) {
                        Image(
                            painter = painterResource(R.drawable.ic_logo),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(colors.inputText),
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(24.dp),
                        )
                    }
                }
            }
            val ping = if (server.IsAuto()) 0L else pingValue
            val showStar = showFavorite && !server.IsAuto()
            if (ping != 0L || showStar) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showStar) {
                        val toggleModifier = if (onFavoriteToggle != null) {
                            Modifier.tvFocusHighlight(cornerRadius = 6.dp)
                                .clickable { onFavoriteToggle.invoke(server) }
                        } else {
                            Modifier
                        }
                        Box(
                            modifier = Modifier
                                .padding(start = 2.dp)
                                .size(28.dp)
                                .starFocusWiring(wiring)
                                .then(toggleModifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(
                                    if (server.isFavorite) R.drawable.ic_star else R.drawable.ic_star_border,
                                ),
                                contentDescription = if (onFavoriteToggle != null) stringResource(R.string.favorite_server_toggle) else null,
                                colorFilter = ColorFilter.tint(if (server.isFavorite) colors.hint else colors.inputText),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    val pingStart = when {
                        showStar -> 8.dp
                        showFlags -> 38.dp
                        else -> 5.dp
                    }
                    Row(
                        modifier = Modifier.padding(start = pingStart),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ping > 0) {
                            Box(
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .size(10.dp)
                                    .background(pingColor(ping), CircleShape),
                            )
                            Text(text = "${ping}ms", color = colors.inputText, fontSize = 12.sp)
                        } else if (ping < 0) {
                            Text(text = "---  ---  ---", color = colors.inputText, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * D-pad wiring for the row's NAME area: DOWN/UP stay in the name column (they never drop into
 * this row's star, which sits directly below the name), LEFT steps into the star. No-op without
 * [wiring] (the collapsed selected row is not part of the dropdown's focus flow).
 */
private fun Modifier.nameFocusWiring(wiring: ServerRowFocusWiring?): Modifier {
    if (wiring == null) return this
    return focusRequester(wiring.name)
        .focusProperties {
            up = wiring.nameUp ?: FocusRequester.Cancel
            down = wiring.nameDown ?: FocusRequester.Cancel
            left = wiring.star ?: FocusRequester.Cancel
        }
}

/**
 * D-pad wiring for the row's star: RIGHT returns to the name, DOWN/UP continue along the name
 * column (DOWN lands on the next row's NAME, not on the next star). No-op when the row has no
 * star (Auto, favorites disabled).
 */
private fun Modifier.starFocusWiring(wiring: ServerRowFocusWiring?): Modifier {
    val star = wiring?.star ?: return this
    return focusRequester(star)
        .focusProperties {
            right = wiring.name
            up = wiring.nameUp ?: FocusRequester.Cancel
            down = wiring.nameDown ?: FocusRequester.Cancel
            left = FocusRequester.Cancel
        }
}



private fun pingColor(ping: Long): Color = when {
    ping < 150 -> Color(0xFF4CAF50)
    ping < 200 -> Color(0xFFFFC107)
    ping < 300 -> Color(0xFFFF9800)
    else -> Color(0xFFF44336)
}
