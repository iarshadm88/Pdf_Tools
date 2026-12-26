package com.yourname.pdftoolkit.ui.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.*
import com.yourname.pdftoolkit.ui.theme.Lightbox

internal enum class ShareChoice { FILE, PAGE, PAGES }

/** Names a file of some pages: "Invoice (pages 1-3, 7).pdf". */
internal fun sharedPagesName(title: String, pages: List<Int>, one: String, many: String): String {
    val list = PageRanges.format(pages).let { if (it.length > 60) it.take(57).substringBeforeLast(',') + "…" else it }
    return "$title (${(if (pages.size == 1) one else many).format(list)}).pdf"
}

@Composable
internal fun BoxScope.ViewerShareSheet(
    visible: Boolean,
    title: String,
    page: Int,
    pageCount: Int,
    preselected: Set<Int>,
    pageVersions: Map<Int, Int>,
    loadThumbnail: suspend (Int) -> Bitmap?,
    onDismiss: () -> Unit,
    onShareFile: (name: String) -> Unit,
    onSharePages: (pages: List<Int>, name: String) -> Unit
) {
    LightboxSheet(visible, stringResource(R.string.action_share), onDismiss) {
        var choice by rememberSaveable(preselected.isEmpty()) {
            mutableStateOf(if (preselected.isEmpty()) ShareChoice.FILE else ShareChoice.PAGES)
        }
        var input by rememberSaveable(preselected) { mutableStateOf(PageRanges.format(preselected.map { it + 1 })) }
        val parsed = remember(input, pageCount) { PageRanges.parse(input, pageCount) }
        // Null until the person types a name; until then it follows what is chosen.
        var typedName by rememberSaveable(title) { mutableStateOf<String?>(null) }
        val pages = when (choice) {
            ShareChoice.FILE -> null
            ShareChoice.PAGE -> listOf(page)
            ShareChoice.PAGES -> (parsed as? PageRanges.Result.Pages)?.pages.orEmpty()
        }
        val suggested = if (pages.isNullOrEmpty()) title else sharedPagesName(
            title, pages, stringResource(R.string.viewer_name_page), stringResource(R.string.viewer_name_pages)
        ).removeSuffix(".pdf")
        val name = typedName ?: suggested
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
            ChoiceRow(
                stringResource(R.string.viewer_share_whole), choice == ShareChoice.FILE, { choice = ShareChoice.FILE },
                detail = pluralStringResource(R.plurals.viewer_page_count, pageCount, pageCount)
            )
            ChoiceRow(
                stringResource(R.string.viewer_share_this_page), choice == ShareChoice.PAGE, { choice = ShareChoice.PAGE },
                detail = stringResource(R.string.cd_page_number, page)
            )
            val open = choice == ShareChoice.PAGES
            Column(if (open) Modifier.background(Lightbox.colors.ground, RoundedCornerShape(22.dp)) else Modifier) {
                ChoiceRow(stringResource(R.string.viewer_share_choose), open, { choice = ShareChoice.PAGES })
                if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    val problem = when (parsed) {
                        is PageRanges.Result.NotANumber -> stringResource(R.string.viewer_pages_unreadable, parsed.text)
                        is PageRanges.Result.OutOfRange ->
                            if (parsed.page < 1) stringResource(R.string.viewer_pages_start_at_one)
                            else pluralStringResource(R.plurals.viewer_pages_too_high, pageCount, pageCount)
                        else -> null
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(stringResource(R.string.viewer_page_numbers)) },
                        placeholder = { Text("1-3, 7") },
                        isError = problem != null,
                        supportingText = {
                            Text(
                                problem ?: pluralStringResource(R.plurals.viewer_pages_selected, pages?.size ?: 0, pages?.size ?: 0),
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        singleLine = true,
                        // Phone keyboards show digits, comma and dash together.
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        textStyle = MaterialTheme.typography.titleLarge,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    val chosen = pages.orEmpty().toSet()
                    LazyRow(
                        state = rememberLazyListState(((chosen.minOrNull() ?: page) - 2).coerceAtLeast(0)),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 10.dp)
                    ) {
                        items(pageCount, key = { it }) { index ->
                            val on = index + 1 in chosen
                            val label = stringResource(R.string.cd_page_number, index + 1)
                            Column(
                                Modifier
                                    .clickable(role = Role.Checkbox) {
                                        input = PageRanges.format(if (on) chosen - (index + 1) else chosen + (index + 1))
                                    }
                                    .semantics(mergeDescendants = true) { contentDescription = label; selected = on },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                PageThumbnail(
                                    index, pageVersions[index] ?: 0, loadThumbnail,
                                    Modifier.size(64.dp, 88.dp)
                                        .then(
                                            if (on) Modifier.border(3.dp, Lightbox.colors.accentLine, RoundedCornerShape(6.dp)) else Modifier
                                        )
                                        .padding(5.dp)
                                )
                                Text(
                                    "${index + 1}",
                                    style = if (on) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
            FileNameField(name, { typedName = it }, Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 14.dp))
        }
        MainButton(
            when {
                pages == null -> stringResource(R.string.viewer_share_file_button)
                else -> pluralStringResource(R.plurals.viewer_share_pages_button, pages.size, pages.size)
            },
            { "${name.trim().ifEmpty { suggested }}.pdf".let { if (pages == null) onShareFile(it) else onSharePages(pages, it) } },
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            enabled = pages == null || pages.isNotEmpty()
        )
    }
}
