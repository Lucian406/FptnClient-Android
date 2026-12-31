package org.fptn.vpn.ui.common

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import kotlinx.coroutines.delay
import org.fptn.vpn.R
import org.fptn.vpn.ui.theme.AppTheme
import org.fptn.vpn.utils.isTv
import org.fptn.vpn.utils.startShareChooserSafely

/**
 * Compose port of `CustomBottomNavigationListener.createShareDialog()`: a QR code for
 * [R.string.play_market_link] plus the HTML info message, "share via message" /
 * "close" actions.
 */
@Composable
fun ShareDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    val qrBitmap = remember { generateQrCode(context.getString(R.string.play_market_link), 500, 500) }
    val qrInteractions = remember { MutableInteractionSource() }
    val qrFocused by qrInteractions.collectIsFocusedAsState()
    val qrFocusRequester = remember { FocusRequester() }

    // AlertDialog opens in a separate window, and LocalDensity from MainActivity is not passed
    // automatically. Capture the density with our custom fontScale override and provide it inside the dialog.
    val dialogDensity = LocalDensity.current

    LaunchedEffect(isTv) {
        if (isTv || FocusHighlightGate.enabled) {
            delay(150)
            runCatching { qrFocusRequester.requestFocus() }
        }
    }

    AlertDialog(
        modifier = Modifier
            .trackFocusHighlightNavKeys()
            .trackFocusHighlightPointer(),
        onDismissRequest = onDismiss,
        text = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                // With fontScale = 1.3×, the HTML description may not fit on small screens.
                // verticalScroll + heightIn(max = 400.dp) ensures that the content stays within
                // the screen bounds and allows the user to scroll through it.
                Column(
                    modifier = Modifier
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp, bottom = 12.dp)
                            .widthIn(max = if (isTv) 300.dp else 260.dp)
                            .fillMaxWidth()
                            .focusRequester(qrFocusRequester)
                            .focusable(interactionSource = qrInteractions)
                            .border(
                                width = if (qrFocused) 3.dp else 2.dp,
                                color = if (qrFocused) {
                                    AppTheme.colors.focus
                                } else {
                                    AppTheme.colors.focus.copy(alpha = 0.55f)
                                },
                                shape = RoundedCornerShape(18.dp),
                            )
                            .padding(8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.play_market_link),
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f),
                        )
                    }
                    HtmlLinkText(
                        html = stringResource(R.string.info_message_html),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    )
                }
            }
        },
        confirmButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = {
                    shareViaMessage(context)
                    onDismiss()
                },
                    modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp),
                ) {
                    Text(stringResource(R.string.share_via_message))
                }
            }
        },
        dismissButton = {
            CompositionLocalProvider(LocalDensity provides dialogDensity) {
                TextButton(onClick = onDismiss, modifier = Modifier.tvFocusHighlight(cornerRadius = 20.dp)) {
                    Text(stringResource(R.string.close_button_text))
                }
            }
        },
    )
}

private fun shareViaMessage(context: android.content.Context) {
    val shareTitle = context.getString(R.string.share_title)
    val shareMessage = context.getString(R.string.share_message)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, shareMessage)
    }
    context.startShareChooserSafely(Intent.createChooser(shareIntent, shareTitle))
}

private fun generateQrCode(text: String, width: Int, height: Int): Bitmap {
    val bitMatrix: BitMatrix = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, width, height)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    for (x in 0 until width) {
        for (y in 0 until height) {
            bitmap.setPixel(x, y, if (bitMatrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        }
    }
    return bitmap
}
