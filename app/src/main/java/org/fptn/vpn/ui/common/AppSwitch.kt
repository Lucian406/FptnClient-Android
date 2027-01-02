package org.fptn.vpn.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.fptn.vpn.ui.theme.AppTheme

// Custom switch instead of Material3's Switch: in Material3 1.4 the thumb Animatable lives in a
// Modifier.Node launched from measure(). When a LazyColumn row is moved/reused while that
// animation runs (enabled-first reordering does exactly that), the coroutine is cancelled with
// the Animatable left at the unchecked value but its target already at the checked value, so the
// thumb stays stuck on the left while the track is checked. Driving the whole transition from
// composition state keeps it consistent across reorders and recompositions.
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val colors = AppTheme.colors
    val pressed by resolvedInteractionSource.collectIsPressedAsState()
    val motionSpec = remember { spring<Color>(dampingRatio = 0.9f, stiffness = 1400f) }
    val thumbMotionSpec = remember { spring<Dp>(dampingRatio = 0.9f, stiffness = 1400f) }

    val disabledTrackColor = colors.textPrimary.copy(alpha = 0.12f).compositeOver(colors.background)
    val disabledThumbColor = colors.textPrimary.copy(alpha = 0.38f).compositeOver(colors.background)
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> if (checked) disabledTrackColor else colors.background
            checked -> colors.accent
            else -> colors.background
        },
        animationSpec = motionSpec,
        label = "appSwitchTrack",
    )
    val thumbColor by animateColorAsState(
        targetValue = when {
            !enabled -> if (checked) colors.background else disabledThumbColor
            checked -> colors.onAccent
            else -> colors.textSecondary
        },
        animationSpec = motionSpec,
        label = "appSwitchThumb",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> if (checked) Color.Transparent else disabledTrackColor
            checked -> Color.Transparent
            else -> colors.textSecondary
        },
        animationSpec = motionSpec,
        label = "appSwitchBorder",
    )

    val thumbSize by animateDpAsState(
        targetValue = when {
            pressed -> 28.dp
            checked -> 24.dp
            else -> 16.dp
        },
        animationSpec = if (pressed) snap() else thumbMotionSpec,
        label = "appSwitchThumbSize",
    )
    val thumbOffset by animateDpAsState(
        targetValue = when {
            pressed && checked -> 22.dp
            pressed -> 2.dp
            checked -> 24.dp
            else -> 8.dp
        },
        animationSpec = if (pressed) snap() else thumbMotionSpec,
        label = "appSwitchThumbOffset",
    )

    val toggleableModifier =
        if (onCheckedChange != null) {
            Modifier
                .minimumInteractiveComponentSize()
                .toggleable(
                    value = checked,
                    onValueChange = onCheckedChange,
                    enabled = enabled,
                    role = Role.Switch,
                    interactionSource = resolvedInteractionSource,
                    indication = null,
                )
        } else {
            Modifier
        }

    Box(
        modifier = modifier
            .then(toggleableModifier)
            .wrapContentSize(Alignment.Center)
            .requiredSize(52.dp, 32.dp)
            .border(2.dp, borderColor, CircleShape)
            .background(trackColor, CircleShape),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .size(thumbSize)
                .indication(
                    interactionSource = resolvedInteractionSource,
                    indication = ripple(bounded = false, radius = 20.dp),
                )
                .background(thumbColor, CircleShape),
        )
    }
}
