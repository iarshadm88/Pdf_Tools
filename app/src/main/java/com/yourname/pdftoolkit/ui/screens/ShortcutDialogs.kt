package com.yourname.pdftoolkit.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileChanges
import com.yourname.pdftoolkit.data.HomeShortcuts
import com.yourname.pdftoolkit.ui.design.LightboxDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/** Puts a PDF on the home screen, step by step. */
@Stable
internal class ShortcutAsker(private val context: android.content.Context, private val scope: CoroutineScope) {
    sealed interface Step {
        object Looking : Step
        data class Name(val file: File) : Step
        /** It is only on loan from another app, or Folix may not look for it. */
        data class Keep(val uri: Uri, val name: String) : Step
    }

    var step by mutableStateOf<Step?>(null)

    fun ask(uri: Uri, name: String) {
        if (!HomeShortcuts.isPossible(context)) return say(R.string.shortcut_impossible)
        step = Step.Looking
        scope.launch {
            val found = FileChanges.find(context, uri, name)
            if (step == Step.Looking) step = if (found is FileChanges.Found.Here) Step.Name(found.file) else Step.Keep(uri, name)
        }
    }

    fun keep(from: Step.Keep) {
        step = Step.Looking
        scope.launch {
            val file = HomeShortcuts.keep(context, from.uri, from.name)
            if (file == null) { step = null; say(R.string.shortcut_no_copy) } else step = Step.Name(file)
        }
    }

    fun add(file: File, label: String) {
        step = null
        scope.launch { if (!HomeShortcuts.add(context, file, label)) say(R.string.shortcut_impossible) }
    }

    private fun say(text: Int) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}

@Composable
internal fun rememberShortcutAsker(): ShortcutAsker {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val asker = remember { ShortcutAsker(context, scope) }
    when (val step = asker.step) {
        null, ShortcutAsker.Step.Looking -> Unit
        is ShortcutAsker.Step.Name -> {
            var label by remember(step) { mutableStateOf(HomeShortcuts.labelFor(step.file.name)) }
            LightboxDialog(
                stringResource(R.string.shortcut_title), { asker.step = null }, stringResource(R.string.shortcut_add), { asker.add(step.file, label) },
                stringResource(R.string.action_cancel), confirmEnabled = label.isNotBlank()
            ) {
                OutlinedTextField(
                    label, { label = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.shortcut_name)) },
                    supportingText = { Text(stringResource(R.string.shortcut_note)) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                )
            }
        }
        is ShortcutAsker.Step.Keep -> LightboxDialog(
            stringResource(R.string.shortcut_loan_title), { asker.step = null }, stringResource(R.string.shortcut_loan_save), { asker.keep(step) }, stringResource(R.string.action_cancel)
        ) { Text(stringResource(R.string.shortcut_loan_text), style = MaterialTheme.typography.bodyLarge) }
    }
    return asker
}
