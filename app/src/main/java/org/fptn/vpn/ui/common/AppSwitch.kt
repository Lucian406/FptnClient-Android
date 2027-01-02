package org.fptn.vpn.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.fptn.vpn.ui.theme.AppTheme

// Material3 1.4 switches the track/thumb colors immediately while the thumb slides and grows
// with the fast spatial spring, so a toggled switch briefly shows a checked track with an
// unchecked thumb. Animate the colors with the same spring to keep both parts in sync.
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val colors = AppTheme.colors
    val colorAnimationSpec = remember { spring<Color>(dampingRatio = 0.9f, stiffness = 1400f) }
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.accent else colors.background,
        animationSpec = colorAnimationSpec,
        label = "appSwitchTrack",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) colors.onAccent else colors.textSecondary,
        animationSpec = colorAnimationSpec,
        label = "appSwitchThumb",
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) Color.Transparent else colors.textSecondary,
        animationSpec = colorAnimationSpec,
        label = "appSwitchBorder",
    )
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        interactionSource = interactionSource,
        colors = SwitchDefaults.colors(
            checkedThumbColor = thumbColor,
            uncheckedThumbColor = thumbColor,
            checkedTrackColor = trackColor,
            uncheckedTrackColor = trackColor,
            checkedBorderColor = borderColor,
            uncheckedBorderColor = borderColor,
        ),
    )
}
