package org.fptn.vpn.ui.login

import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import org.fptn.vpn.utils.isTv
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.elvishew.xlog.XLog
import kotlinx.coroutines.launch
import org.fptn.vpn.R
import org.fptn.vpn.ui.common.AppLanguageState
import org.fptn.vpn.ui.common.tvHideKeyboardOnFocus
import org.fptn.vpn.ui.common.tvTextFieldBackHandler
import org.fptn.vpn.ui.common.ClearFocusAfterDialog
import org.fptn.vpn.ui.common.HtmlLinkText
import org.fptn.vpn.ui.common.LanguageDialog
import org.fptn.vpn.ui.common.LegacyPillButton
import org.fptn.vpn.ui.common.legacyDrawableBackground
import org.fptn.vpn.ui.common.textFieldFocusKeys
import org.fptn.vpn.ui.common.tvFocusHighlight
import org.fptn.vpn.utils.ResourcesUtils.getStringResourceByName
import org.fptn.vpn.vpnclient.exception.ErrorCode
import org.fptn.vpn.vpnclient.exception.PVNClientException
import org.fptn.vpn.ui.common.TokenImportError
import org.fptn.vpn.ui.common.TokenImportErrorDialog
import org.fptn.vpn.ui.common.rememberTokenFilePicker
import org.fptn.vpn.ui.theme.AppTheme

private const val TAG = "LoginScreen"
private val TOKEN_CLIPBOARD_PREFIXES = listOf("fptn:", "fptnb:")

/**
 * Compose port of the legacy `LoginActivity` / `login_layout.xml`. Reuses
 * [LoginActivityViewModel] unchanged; only the view layer is new.
 */
@Composable
fun LoginScreen(
    onLoginSuccess: () -> Unit,
    onNavigateThemes: () -> Unit,
    viewModel: LoginActivityViewModel = viewModel(),
) {
    val context = LocalContext.current
    val isTv = remember { context.isTv() }
    val coroutineScope = rememberCoroutineScope()
    val errorText by viewModel.errorTextLiveData.observeAsState("")
    val language = AppLanguageState.language
    var showLanguageDialog by remember { mutableStateOf(false) }
    var tokenText by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    val interactionSource = remember { MutableInteractionSource() }
    val loginButtonRequester = remember { FocusRequester() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val keyboardController = LocalSoftwareKeyboardController.current

    // TV-only: file import for token
    var importError by remember { mutableStateOf<TokenImportError?>(null) }
    val launchFilePicker = if (isTv) {
        rememberTokenFilePicker(
            onTokenLoaded = { content ->
                tokenText = TextFieldValue(content, selection = TextRange(content.length))
            },
            onError = { error -> importError = error }
        )
    } else {
        null
    }

    // The legacy field never shows the soft keyboard (it's meant to be pasted into), so hide it
    // the moment focus lands here, matching `setShowSoftInputOnFocus(false)`.
    LaunchedEffect(isFocused) {
        if (isFocused) keyboardController?.hide()
    }

    LaunchedEffect(isTv) {
        if (isTv) {
            kotlinx.coroutines.delay(150)
            runCatching { loginButtonRequester.requestFocus() }
        }
    }

    fun onPaste() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.text?.toString()?.trim()
        if (text != null && TOKEN_CLIPBOARD_PREFIXES.any { text.startsWith(it) }) {
            tokenText = TextFieldValue(text, selection = TextRange(text.length))
        }
    }

    fun onLogin() {
        coroutineScope.launch {
            try {
                viewModel.parseAndSaveToken(tokenText.text)
                onLoginSuccess()
            } catch (e: Exception) {
                XLog.tag(TAG).e("Login failed: %s", e.message)
                val localizedMessage = if (e is PVNClientException && e.errorCode != ErrorCode.UNKNOWN_ERROR) {
                    getStringResourceByName(context, e.errorCode.value) ?: e.message.orEmpty()
                } else {
                    e.message.orEmpty()
                }
                Toast.makeText(context, localizedMessage, Toast.LENGTH_SHORT).show()
                viewModel.errorTextLiveData.postValue(localizedMessage)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .legacyDrawableBackground(R.drawable.application_background)
            .safeDrawingPadding()
            .onPreviewKeyEvent { event ->
                if (isTv && isFocused && event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                    loginButtonRequester.requestFocus()
                    true
                } else {
                    false
                }
            }
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (isTv) Arrangement.Top else Arrangement.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.icon_account_circle_100),
            contentDescription = null,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(AppTheme.colors.textPrimary),
            modifier = Modifier.size(if (isTv) 72.dp else 160.dp),
        )

        HtmlLinkText(
            html = stringResource(R.string.telegram_bot_html),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (isTv) 12.dp else 32.dp),
            color = AppTheme.colors.textPrimary,
            fontSize = 16.sp,
            padding = PaddingValues(8.dp),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp, max = 140.dp)
                .padding(top = if (isTv) 8.dp else 16.dp)
                .legacyDrawableBackground(R.drawable.round_back_white10_20)
                .tvFocusHighlight(interactionSource = interactionSource, cornerRadius = 12.dp),
        ) {
            BasicTextField(
                value = tokenText,
                onValueChange = { tokenText = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopStart)
                    .padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 76.dp)
                    .textFieldFocusKeys()
                    .tvHideKeyboardOnFocus()
                    .tvTextFieldBackHandler()
                    .focusProperties {
                        down = loginButtonRequester
                    },
                textStyle = TextStyle(color = AppTheme.colors.inputText, fontSize = 16.sp),
                singleLine = false,
                maxLines = 5,
                cursorBrush = SolidColor(AppTheme.colors.inputText),
                interactionSource = interactionSource,
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.TopStart) {
                        if (tokenText.text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.paste_your_token),
                                color = AppTheme.colors.placeholder,
                                fontSize = 16.sp,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_content_paste_24),
                    contentDescription = stringResource(R.string.paste_button),
                    tint = AppTheme.colors.inputText,
                    modifier = Modifier
                        .size(24.dp)
                        .tvFocusHighlight(cornerRadius = 6.dp)
                        .clickable { onPaste() },
                )
                Icon(
                    painter = painterResource(R.drawable.ic_baseline_close_24),
                    contentDescription = stringResource(R.string.clear_button),
                    tint = AppTheme.colors.inputText,
                    modifier = Modifier
                        .padding(start = 12.dp)
                        .size(24.dp)
                        .tvFocusHighlight(cornerRadius = 6.dp)
                        .clickable { tokenText = TextFieldValue("") },
                )
            }
        }

        LegacyPillButton(
            text = stringResource(R.string.login_button),
            backgroundDrawable = R.drawable.round_back_secondary_100,
            textColor = AppTheme.colors.onAccent,
            onClick = ::onLogin,
            modifier = Modifier.padding(top = if (isTv) 10.dp else 32.dp),
            focusRequester = loginButtonRequester,
        )
        // TV-only: import token from .txt file
        if (isTv && launchFilePicker != null) {
            LegacyPillButton(
                text = stringResource(R.string.token_import_from_file),
                backgroundDrawable = R.drawable.round_back_secondary_100,
                textColor = AppTheme.colors.onAccent,
                onClick = launchFilePicker,
                modifier = Modifier.padding(top = if (isTv) 10.dp else 16.dp),
            )
        }
        LegacyPillButton(
            text = stringResource(R.string.change_language),
            backgroundDrawable = R.drawable.round_back_secondary_cancel_100,
            textColor = AppTheme.colors.onAccent,
            onClick = { showLanguageDialog = true },
            modifier = Modifier.padding(top = if (isTv) 10.dp else 16.dp),
        )
        LegacyPillButton(
            text = stringResource(R.string.change_theme),
            backgroundDrawable = R.drawable.round_back_secondary_cancel_100,
            textColor = AppTheme.colors.onAccent,
            onClick = onNavigateThemes,
            modifier = Modifier.padding(top = if (isTv) 10.dp else 16.dp),
        )
        if (errorText.isNotEmpty()) {
            Text(
                text = errorText,
                color = AppTheme.colors.hint,
                modifier = Modifier.padding(start = 5.dp, top = 20.dp, end = 20.dp, bottom = 20.dp),
            )
        }
    }

    if (showLanguageDialog) {
        LanguageDialog(
            selectedLanguage = language,
            onSelect = { selected ->
                showLanguageDialog = false
                AppLanguageState.set(context, selected)
            },
            onDismiss = { showLanguageDialog = false },
        )
    }

    // Same as in HomeScreen / BypassMethodsScreen: closing the dialog must not reveal the
    // screen's stale focus as a yellow highlight (phones with a hardware keyboard).
    ClearFocusAfterDialog(dialogOpen = importError != null || showLanguageDialog)

    // TV-only: file import error dialog
    if (importError != null) {
        TokenImportErrorDialog(
            error = importError,
            onDismiss = { importError = null }
        )
    }
}
