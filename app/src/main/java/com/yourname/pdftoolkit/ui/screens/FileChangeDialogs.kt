package com.yourname.pdftoolkit.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.data.FileChanges
import com.yourname.pdftoolkit.ui.design.LightboxDialog
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.launch
import java.io.File

/** A file is about to be renamed or deleted. */
internal sealed interface FileChange {
    object Looking : FileChange
    data class Rename(val file: File) : FileChange
    data class Delete(val file: File) : FileChange
    object NeedsAccess : FileChange
    object Nowhere : FileChange
}

@Composable
internal fun FileChangeDialogs(change: FileChange?, onAllow: () -> Unit, onDone: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    @Composable fun Said(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)
    when (change) {
        null, FileChange.Looking -> Unit
        is FileChange.Rename -> {
            var name by remember(change) { mutableStateOf(change.file.nameWithoutExtension) }
            var taken by remember(change) { mutableStateOf(false) }
            fun rename() {
                scope.launch {
                    when (FileChanges.rename(context, change.file, name)) {
                        FileChanges.Renamed.DONE -> { onClose(); onDone() }
                        FileChanges.Renamed.TAKEN -> taken = true
                        FileChanges.Renamed.FAILED -> { onClose(); Toast.makeText(context, R.string.files_rename_failed, Toast.LENGTH_LONG).show() }
                    }
                }
            }
            LightboxDialog(
                stringResource(R.string.files_rename_title), onClose, stringResource(R.string.action_rename), ::rename,
                stringResource(R.string.action_cancel), confirmEnabled = FileChanges.clean(name) != null
            ) {
                OutlinedTextField(
                    name, { name = it; taken = false }, isError = taken, singleLine = true,
                    supportingText = { Text(stringResource(if (taken) R.string.files_rename_taken else R.string.files_in_folder, placeOf(change.file))) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (FileChanges.clean(name) != null) rename() }),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                )
            }
        }
        is FileChange.Delete -> LightboxDialog(
            stringResource(R.string.files_delete_title), onClose, stringResource(R.string.action_delete), {
                onClose()
                scope.launch {
                    if (FileChanges.delete(context, change.file)) onDone()
                    else Toast.makeText(context, R.string.files_delete_failed, Toast.LENGTH_LONG).show()
                }
            }, stringResource(R.string.action_cancel), danger = true
        ) {
            Said(change.file.name)
            Text(stringResource(R.string.files_in_folder, placeOf(change.file)), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
            Said(stringResource(R.string.files_delete_text))
        }
        FileChange.NeedsAccess -> LightboxDialog(
            stringResource(R.string.files_access_title), onClose, stringResource(R.string.files_phone_allow), { onClose(); onAllow() }, stringResource(R.string.action_cancel)
        ) { Said(stringResource(R.string.files_access_text)) }
        FileChange.Nowhere -> LightboxDialog(
            stringResource(R.string.files_nowhere_title), onClose, stringResource(R.string.action_ok), onClose
        ) { Said(stringResource(R.string.files_nowhere_text)) }
    }
}

private fun placeOf(file: File): String = file.parentFile?.name.orEmpty()
