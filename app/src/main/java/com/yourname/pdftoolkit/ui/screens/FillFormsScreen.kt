/* Modified from the original PDF Toolkit (Apache License 2.0). See docs/NOTICE.md. */
package com.yourname.pdftoolkit.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileManager
import com.yourname.pdftoolkit.data.OperationType
import com.yourname.pdftoolkit.domain.operations.*
import com.yourname.pdftoolkit.ui.components.*
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox
import android.util.Log
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.yourname.pdftoolkit.ui.forms.FormPage
import com.yourname.pdftoolkit.ui.forms.FormPlace
import com.yourname.pdftoolkit.ui.forms.FormState
import com.yourname.pdftoolkit.ui.forms.PdfForm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Fills in a form on its own pages. */
@Composable
fun FillFormsScreen(onNavigateBack: () -> Unit, initialUri: Uri? = null) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_fill_forms)
    val picked = rememberPickedPdf(initialUri)
    val run = rememberToolRun()
    val file = picked.file
    var state by remember(file) { mutableStateOf<FormState?>(null) }
    var problem by remember(file) { mutableStateOf<Int?>(null) }
    var fixed by remember { mutableStateOf(false) }
    var list by remember(file) { mutableStateOf<Int?>(null) }
    LaunchedEffect(file) {
        if (file == null) return@LaunchedEffect
        var form: PdfForm? = null
        try {
            form = PdfForm.open(context, file.uri)
            if (form.places.isEmpty()) problem = R.string.fill_none
            else {
                state = FormState(form)
                kotlinx.coroutines.awaitCancellation()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: InvalidPasswordException) {
            problem = R.string.crop_locked
        } catch (e: Throwable) {
            Log.w("FillForms", "The form cannot be opened: ${e.javaClass.simpleName}")
            problem = R.string.crop_unreadable
        } finally {
            withContext(NonCancellable) { form?.pages?.close() }
        }
    }
    val now = state
    if (file == null || now == null) {
        ToolStart(title, onNavigateBack, LightboxIcons.Form, stringResource(R.string.fill_no_pdf), picked, problem)
        return
    }
    val current = now.current
    val places = now.form.places
    androidx.activity.compose.BackHandler(enabled = current != null) { now.choose(null) }
    ToolFrame(title, onNavigateBack, bottom = {
        if (current != null) FloatingSurface(Modifier.fillMaxWidth(), RoundedCornerShape(30.dp)) {
            Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                LightboxIconButton(LightboxIcons.Previous, stringResource(R.string.fill_previous), { now.step(-1) }, enabled = current > 0)
                Text(
                    now.nameOf(current, stringResource(R.string.fill_field_of, current + 1, places.size)), Modifier.weight(1f).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                LightboxIconButton(LightboxIcons.Next, stringResource(R.string.fill_next), { now.step(1) }, enabled = current < places.lastIndex)
                QuietButton(stringResource(R.string.action_done), { now.choose(null) })
            }
        } else {
            if (!run.isBusy) ToolSwitch(stringResource(R.string.fill_fix), fixed, stringResource(R.string.fill_fix_note)) { fixed = it }
            val changed = now.changed
            ToolAction(run, stringResource(R.string.fill_save_filled), stringResource(R.string.fill_working), enabled = changed.isNotEmpty() || fixed) {
                run.save(FileManager.keepName(file.name), file.name, OperationType.FILL_FORMS) { output, onProgress ->
                    val written = now.form.written(changed)
                    val result = PdfFormFiller().fillForm(context, file.uri, Uri.fromFile(output), written, fixed) { onProgress(it / 100f) }
                    if (!result.success) throw ToolProblem(context.getString(R.string.viewer_failed))
                    val missing = written.size - result.fieldsUpdated
                    // Said out loud: a form that silently lacks a name is worse than one that is not saved.
                    if (missing > 0 && result.fieldsUpdated == 0) throw ToolProblem(context.getString(R.string.fill_letters))
                    context.resources.getQuantityString(R.plurals.fill_done_note, result.fieldsUpdated, result.fieldsUpdated) +
                        if (missing > 0) "\n" + context.resources.getQuantityString(R.plurals.fill_missing, missing, missing) else ""
                }
            }
        }
    }) {
        if (current == null) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                ToolFile(file.name, pluralStringResource(R.plurals.fill_fields, places.size, places.size), picked::pick)
            }
            if (now.form.pages.sizes.size > 1) Box(Modifier.padding(horizontal = 24.dp)) {
                ToolStepper(stringResource(R.string.crop_page_of, now.form.pages.sizes.size), now.page + 1, 1..now.form.pages.sizes.size) { now.page = it - 1 }
            }
        }
        FormPage(now, !run.isBusy, { list = it }, Modifier.weight(1f).fillMaxWidth())
    }
    val open = list
    if (open != null) ChoiceDialog(places[open], now, stringResource(R.string.fill_field, open + 1)) { list = null }
    ToolOutcome(run, stringResource(R.string.fill_form_filled))
}

@Composable
private fun ChoiceDialog(place: FormPlace, state: FormState, fallback: String, onClose: () -> Unit) {
    var value by remember { mutableStateOf(state.values[place.field].orEmpty()) }
    LightboxDialog(
        place.label ?: fallback, onClose, stringResource(R.string.action_done), { state.values[place.field] = value; onClose() }, stringResource(R.string.action_cancel)
    ) {
        if (place.canType) OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(16.dp))
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(place.options.size) { index -> place.options[index].let { option -> ChoiceRow(option, option == value, { value = option }) } }
        }
    }
}
