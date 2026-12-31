package com.yourname.pdftoolkit.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** What somebody has left on a page, for its small picture. */
internal data class PageSigns(val bookmark: Boolean = false, /** In the colour it was marked with. */ val marked: Color? = null, val note: Boolean = false) {
    val isEmpty get() = !bookmark && marked == null && !note

    companion object {
        private val YELLOW = Color(0xFFF2C230)

        fun of(bookmarks: List<Int>, marks: List<PageMark>): Map<Int, PageSigns> {
            val found = HashMap<Int, PageSigns>()
            fun change(page: Int, how: (PageSigns) -> PageSigns) { found[page] = how(found[page] ?: PageSigns()) }
            bookmarks.forEach { page -> change(page) { it.copy(bookmark = true) } }
            marks.forEach { mark ->
                change(mark.page) { if (mark.kind == PageMarkKind.NOTE) it.copy(note = true) else it.copy(marked = it.marked ?: mark.color?.copy(alpha = 1f) ?: YELLOW, note = it.note || !mark.note.isNullOrBlank()) }
            }
            return found
        }
    }
}

/** For screen readers, behind the number of the page. */
@Composable
internal fun PageSigns?.said(): String = if (this == null) "" else listOfNotNull(
    if (bookmark) stringResource(R.string.sign_bookmark) else null, if (marked != null) stringResource(R.string.sign_marks) else null, if (note) stringResource(R.string.pdf_note) else null
).joinToString("") { ", $it" }

/** Lies over the small picture of a page: a ribbon, a stripe of colour, and a little note. */
@Composable
internal fun BoxScope.SignsOver(signs: PageSigns?, size: Dp = 13.dp) {
    if (signs == null || signs.isEmpty) return
    if (signs.bookmark) Icon(LightboxIcons.Bookmarked, null, Modifier.align(Alignment.TopEnd).size(size), tint = Color(0xFFD9402B))
    if (signs.marked != null || signs.note) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        signs.marked?.let { Box(Modifier.size(size, size * 0.5f).background(it, RoundedCornerShape(2.dp)).border(0.7.dp, Color(0x99000000), RoundedCornerShape(2.dp))) }
        if (signs.note) Box(Modifier.size(size * 0.62f).background(Color(0xFF2F7DE0), RoundedCornerShape(1.5.dp)).border(0.7.dp, Color.White, RoundedCornerShape(1.5.dp)))
    }
}

internal enum class PageAct { LEFT, RIGHT, BOOKMARK, SHARE, DELETE }

/** What can be done with one page, from its small picture. */
@Composable
internal fun PageMenu(open: Boolean, number: Int, isBookmarked: Boolean, isOnly: Boolean, onDismiss: () -> Unit, onAct: (PageAct) -> Unit) =
    DropdownMenu(open, onDismiss, Modifier.background(Lightbox.colors.surface)) {
        Text(stringResource(R.string.cd_page_number, number), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall)
        @Composable fun item(text: Int, icon: ImageVector, act: PageAct, enabled: Boolean = true) = DropdownMenuItem(
            { Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, color = if (act == PageAct.DELETE && enabled) Lightbox.colors.danger else Color.Unspecified) },
            { onDismiss(); onAct(act) }, leadingIcon = { Icon(icon, null) }, enabled = enabled
        )
        item(R.string.page_turn_left, LightboxIcons.RotateLeft, PageAct.LEFT)
        item(R.string.page_turn_right, LightboxIcons.RotateRight, PageAct.RIGHT)
        item(if (isBookmarked) R.string.viewer_bookmark_remove else R.string.viewer_bookmark_add, if (isBookmarked) LightboxIcons.Bookmarked else LightboxIcons.Bookmark, PageAct.BOOKMARK)
        item(R.string.page_share, LightboxIcons.Share, PageAct.SHARE)
        item(R.string.page_delete, LightboxIcons.Delete, PageAct.DELETE, !isOnly)
    }
