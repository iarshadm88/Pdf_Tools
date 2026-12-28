package com.yourname.pdftoolkit.ui.forms

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.theme.Lightbox
import kotlinx.coroutines.launch

private val Ink = Color(0xFF10131A)
private val Field = Color(0xFF1B3FE0)

/** What is filled in, and where one is. */
@Stable
class FormState(val form: PdfForm) {
    val values = mutableStateMapOf<String, String>().apply { putAll(form.values) }
    var page by mutableIntStateOf(form.places.firstOrNull()?.page ?: 0)
    /** The place that is being filled in, by its number. */
    var current by mutableStateOf<Int?>(null)
        private set

    val changed: Map<String, String> get() = values.filter { (name, value) -> form.values[name] != value }

    fun choose(number: Int?) {
        current = number
        if (number != null) page = form.places[number].page
    }

    /** The place after the current one, or before it. */
    fun step(by: Int) {
        val at = (current ?: return) + by
        if (at in form.places.indices) choose(at)
    }

    /** What a screen reader calls it: the name the PDF gives for people, or its number. */
    fun nameOf(number: Int, fallback: String) = form.places[number].label ?: fallback
}

/** One page of a form. Its fields are filled in right there; the page comes closer to the one that is chosen. */
@Composable
fun FormPage(state: FormState, enabled: Boolean, onList: (Int) -> Unit, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.clipToBounds(), Alignment.TopCenter) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val size = state.form.pages.sizes[state.page]
    val viewWidth = constraints.maxWidth.toFloat()
    val viewHeight = constraints.maxHeight.toFloat()
    val width = minOf(viewWidth, with(density) { 640.dp.toPx() })
    val height = width * size.height / size.width
    val scale = remember { Animatable(1f) }
    val place = remember { Animatable(Offset.Zero, Offset.VectorConverter) }

    fun within(at: Offset, zoom: Float): Offset {
        fun axis(value: Float, view: Float, content: Float) = if (content <= view) (view - content) / 2f else value.coerceIn(view - content, 0f)
        return Offset(axis(at.x, viewWidth, width * zoom), if (height * zoom <= viewHeight) 0f else axis(at.y, viewHeight, height * zoom))
    }

    val current = state.current
    LaunchedEffect(state.page, viewWidth) {
        if (state.current == null) {
            scale.snapTo(1f)
            place.snapTo(within(Offset.Zero, 1f))
        }
    }
    LaunchedEffect(current, viewWidth, viewHeight, state.page) {
        val target = current?.let { state.form.places[it] } ?: return@LaunchedEffect
        val high = (target.box.bottom - target.box.top) * height
        val wide = (target.box.right - target.box.left) * width
        val line = if (target.isMultiline) target.letterSize * width / size.width * 1.6f else high
        val zoom = minOf(with(density) { 32.dp.toPx() } / line, viewWidth * 0.92f / wide, 5f).coerceAtLeast(1f)
        val middle = Offset((target.box.left + target.box.right) / 2f * width, (target.box.top * height + minOf(high, viewHeight * 0.6f / zoom) / 2f))
        val to = within(Offset(viewWidth / 2f - middle.x * zoom, viewHeight * 0.4f - middle.y * zoom), zoom)
        launch { scale.animateTo(zoom, tween(260)) }
        place.animateTo(to, tween(260))
    }

    // Sharp enough for where it is looked at from.
    val longest = if (scale.targetValue > 1.6f) 3000 else 1600
    var picture by remember(state.form) { mutableStateOf<Pair<Int, Bitmap>?>(null) }
    LaunchedEffect(state.page, longest) { state.form.pages.picture(state.page, longest)?.let { picture = state.page to it } }

    Box(
        Modifier.fillMaxSize().pointerInput(viewWidth, viewHeight, height) {
            detectTransformGestures { middle, pan, change, _ ->
                val zoom = (scale.value * change).coerceIn(1f, 6f)
                val real = zoom / scale.value
                val to = within(middle - (middle - place.value) * real + pan, zoom)
                scope.launch { scale.snapTo(zoom) }
                scope.launch { place.snapTo(to) }
            }
        }
    )
    Box(
        Modifier.align(Alignment.TopStart).requiredSizeOf(width, height).graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = scale.value
            scaleY = scale.value
            translationX = place.value.x
            translationY = place.value.y
        }.background(Lightbox.colors.paper)
    ) {
        val shown = picture?.takeIf { it.first == state.page }?.second
        if (shown != null) Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        else CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), color = Lightbox.colors.accentLine, strokeWidth = 2.dp)
        state.form.places.forEachIndexed { number, item ->
            if (item.page == state.page) key(number) {
                val x = with(density) { (item.box.left * width).toDp() }
                val y = with(density) { (item.box.top * height).toDp() }
                val w = with(density) { ((item.box.right - item.box.left) * width).toDp() }
                val h = with(density) { ((item.box.bottom - item.box.top) * height).toDp() }
                val name = state.nameOf(number, stringResource(R.string.fill_field, number + 1))
                Box(
                    Modifier.absoluteOffset(x, y).requiredSize(w, h)
                        .background(Field.copy(alpha = if (number == current) 0.04f else 0.10f))
                        .border(if (number == current) 1.dp else 0.5.dp, Field.copy(alpha = if (number == current) 1f else 0.45f))
                ) { Place(state, number, item, name, width / size.width, enabled) { onList(number) } }
            }
        }
    }
}

@Composable
private fun Place(state: FormState, number: Int, item: FormPlace, name: String, scale: Float, enabled: Boolean, onList: () -> Unit) {
    val density = LocalDensity.current
    val value = state.values[item.field].orEmpty()
    val letters = TextStyle(
        color = Ink, fontSize = with(density) { (item.letterSize * scale).toSp() }, lineHeight = with(density) { (item.letterSize * scale * 1.2f).toSp() },
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    )
    val gap = with(density) { (2f * scale).toDp() }
    when (item.kind) {
        FormPlace.Kind.TEXT -> {
            val focus = remember { FocusRequester() }
            LaunchedEffect(state.current == number) { if (state.current == number) focus.requestFocus() }
            val isLast = number == state.form.places.lastIndex
            BasicTextField(
                value, { typed -> state.values[item.field] = item.longest?.let(typed::take) ?: typed },
                Modifier.fillMaxSize().padding(horizontal = gap).focusRequester(focus)
                    .onFocusChanged { if (it.isFocused && state.current != number) state.choose(number) }
                    .semantics { contentDescription = name },
                enabled = enabled, textStyle = letters, singleLine = !item.isMultiline, cursorBrush = SolidColor(Field),
                visualTransformation = if (item.isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = if (item.isMultiline) ImeAction.Default else if (isLast) ImeAction.Done else ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { state.step(1) }, onDone = { state.choose(null) }),
                decorationBox = { inner -> Box(Modifier.fillMaxSize(), if (item.isMultiline) Alignment.TopStart else Alignment.CenterStart) { inner() } }
            )
        }
        FormPlace.Kind.CHECK -> Box(
            Modifier.fillMaxSize().toggleable(value == PdfForm.ON, enabled, Role.Checkbox) {
                state.choose(null)
                state.values[item.field] = if (it) PdfForm.ON else ""
            }.semantics { contentDescription = name }
        ) { if (value == PdfForm.ON) Tick() }
        FormPlace.Kind.RADIO -> Box(
            Modifier.fillMaxSize().selectable(value == item.option && value.isNotEmpty(), enabled, Role.RadioButton) {
                state.choose(null)
                state.values[item.field] = item.option
            }.semantics { contentDescription = "$name, ${item.option}" },
            Alignment.Center
        ) { if (value == item.option && value.isNotEmpty()) Box(Modifier.fillMaxSize(0.55f).background(Ink, CircleShape)) }
        FormPlace.Kind.LIST -> Box(
            Modifier.fillMaxSize().clickable(enabled, role = Role.DropdownList) { state.choose(null); onList() }
                .semantics { contentDescription = name; stateDescription = value }.padding(horizontal = gap),
            Alignment.CenterStart
        ) { Text(value, style = letters, maxLines = 1) }
    }
}

@Composable
private fun Tick() = Canvas(Modifier.fillMaxSize()) {
    val path = Path().apply {
        moveTo(size.width * 0.2f, size.height * 0.52f)
        lineTo(size.width * 0.42f, size.height * 0.74f)
        lineTo(size.width * 0.8f, size.height * 0.26f)
    }
    drawPath(path, Ink, style = Stroke(minOf(size.width, size.height) * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
private fun Modifier.requiredSizeOf(width: Float, height: Float): Modifier = with(LocalDensity.current) { wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(width.toDp(), height.toDp()) }
