package com.yourname.pdftoolkit.ui.crop

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.components.ChoicePills
import com.yourname.pdftoolkit.ui.components.CropFrame
import com.yourname.pdftoolkit.ui.components.CropMargins
import com.yourname.pdftoolkit.ui.components.ToolCard
import com.yourname.pdftoolkit.ui.components.ToolNote
import com.yourname.pdftoolkit.ui.components.ToolPage
import com.yourname.pdftoolkit.ui.components.ToolSlider
import com.yourname.pdftoolkit.ui.components.ToolStepper
import com.yourname.pdftoolkit.ui.components.ToolSwitch
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.PillButton
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Cropping, on any page of a PDF. The same as a tool of its own and in the viewer; they only differ in what
 * becomes of the result, which is up to [bottom].
 */
@Composable
fun CropPane(
    state: CropState, pages: CropPages, onBack: () -> Unit, onUncover: () -> Unit,
    top: @Composable ColumnScope.() -> Unit = {}, bottom: @Composable ColumnScope.() -> Unit
) {
    var picture by remember(pages) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pages, state.page) { pages.picture(state.page, 1100)?.let { picture = it } }
    val chosen = state.chosen()
    // Apart from the rest: this compiler takes the "no picture" of one argument for granted in the next ones.
    val shown = picture
    val description = stringResource(R.string.tool_preview, state.page + 1)
    val preview: @Composable (Modifier) -> Unit = { place ->
        Box(place, Alignment.Center) {
            if (shown == null) CircularProgressIndicator(Modifier.size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)
            else CropFrame(shown, description, state.frame(state.page), chosen == null || state.page in chosen, state::drag)
        }
    }
    ToolPage(
        stringResource(R.string.tool_crop_pdf), onBack, preview = preview, bottom = bottom,
        previewHeight = (LocalConfiguration.current.screenHeightDp * 0.44f).dp.coerceAtLeast(260.dp)
    ) {
        if (state.pageCount > 1) ToolStepper(stringResource(R.string.crop_page_of, state.pageCount), state.page + 1, 1..state.pageCount) { state.page = it - 1 }
        FitButton(state, pages)
        top()
        if (state.pageCount > 1) {
            ToolCard(stringResource(R.string.crop_which)) {
                ChoicePills(
                    listOf(
                        CropWhich.ALL to stringResource(R.string.crop_which_all), CropWhich.THIS to stringResource(R.string.crop_which_this),
                        CropWhich.SOME to stringResource(R.string.crop_which_some)
                    ),
                    state.which, { state.which = it }
                )
                if (state.which == CropWhich.SOME) OutlinedTextField(
                    state.some, { state.some = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.crop_pages_label)) },
                    isError = state.some.isNotBlank() && chosen == null,
                    supportingText = { if (state.some.isNotBlank() && chosen == null) Text(stringResource(R.string.crop_pages_wrong, state.pageCount)) }
                )
            }
            if (state.which != CropWhich.THIS) ToolCard(stringResource(R.string.crop_share)) {
                ChoicePills(
                    listOf(
                        CropShare.SAME to stringResource(R.string.crop_share_same), CropShare.SIDES to stringResource(R.string.crop_share_sides),
                        CropShare.EACH to stringResource(R.string.crop_share_each)
                    ),
                    state.share, { state.share = it }
                )
                when (state.share) {
                    CropShare.SAME -> Unit
                    CropShare.SIDES -> Text(stringResource(if (state.page % 2 == 0) R.string.crop_share_odd_note else R.string.crop_share_even_note), style = noteStyle(), color = Lightbox.colors.muted)
                    CropShare.EACH -> Text(stringResource(R.string.crop_share_each_note), style = noteStyle(), color = Lightbox.colors.muted)
                }
            }
        }
        ToolCard(stringResource(R.string.crop_shape)) {
            ChoicePills(
                listOf(
                    CropShape.FREE to stringResource(R.string.crop_shape_free), CropShape.PAGE to stringResource(R.string.crop_shape_page),
                    CropShape.A4 to stringResource(R.string.crop_shape_a4), CropShape.SQUARE to stringResource(R.string.crop_shape_square),
                    CropShape.OWN to stringResource(R.string.crop_shape_own)
                ),
                state.shape, { state.shape = it }
            )
            if (state.shape == CropShape.OWN) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    @Composable
                    fun number(value: String, name: Int, onValue: (String) -> Unit) = OutlinedTextField(
                        value, onValue, Modifier.weight(1f), singleLine = true, label = { Text(stringResource(name)) }, isError = state.isOwnSizeWrong,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    number(state.ownWidth, R.string.crop_own_width) { state.ownWidth = it }
                    number(state.ownHeight, R.string.crop_own_height) { state.ownHeight = it }
                }
                Text(stringResource(R.string.crop_own_note), style = noteStyle(), color = Lightbox.colors.muted)
            }
        }
        if (state.shape == CropShape.FREE) ToolCard(stringResource(R.string.crop_cut_off)) {
            val margins = state.frame(state.page)
            @Composable
            fun side(name: Int, value: Float, other: Float, onValue: (Float) -> Unit) = ToolSlider(
                stringResource(name), stringResource(R.string.tool_percent, (value * 100).toInt()), value, 0f..(1f - CropMargins.LEAST - other).coerceAtLeast(0.01f), onValue
            )
            side(R.string.side_left, margins.left, margins.right) { state.change(margins.copy(left = it)) }
            side(R.string.side_top, margins.top, margins.bottom) { state.change(margins.copy(top = it)) }
            side(R.string.side_right, margins.right, margins.left) { state.change(margins.copy(right = it)) }
            side(R.string.side_bottom, margins.bottom, margins.top) { state.change(margins.copy(bottom = it)) }
        }
        ToolCard {
            ToolSwitch(stringResource(R.string.crop_for_good), state.forGood) { state.forGood = it }
            Text(stringResource(if (state.forGood) R.string.crop_for_good_note else R.string.crop_hidden_note), style = noteStyle(), color = Lightbox.colors.muted)
        }
        if (pages.hidden.isNotEmpty()) ToolCard(stringResource(R.string.crop_before)) {
            Text(pluralStringResource(R.plurals.crop_before_note, pages.hidden.size, pages.hidden.size), style = noteStyle(), color = Lightbox.colors.muted)
            PillButton(LightboxIcons.Undo, stringResource(R.string.crop_uncover), onUncover, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun noteStyle() = androidx.compose.material3.MaterialTheme.typography.bodyMedium

/** Looks where the content is, and sets the frame around it. */
@Composable
private fun FitButton(state: CropState, pages: CropPages) {
    val scope = rememberCoroutineScope()
    var looking by remember { mutableStateOf<Job?>(null) }
    var at by remember { mutableIntStateOf(0) }
    var nothing by remember { mutableStateOf(false) }
    val busy = looking != null
    PillButton(
        if (busy) LightboxIcons.Close else LightboxIcons.Crop,
        if (busy) stringResource(R.string.crop_fitting, at) else stringResource(R.string.crop_fit),
        {
            if (busy) {
                looking?.cancel()
                looking = null
            } else looking = scope.launch {
                try {
                    nothing = false
                    var found = false
                    at = 0
                    state.fit { page ->
                        at++
                        pages.content(page)?.also { found = true }
                    }
                    nothing = !found
                } finally {
                    looking = null
                }
            }
        },
        Modifier.fillMaxWidth()
    )
    if (nothing) ToolNote(stringResource(R.string.crop_fit_nothing))
}
