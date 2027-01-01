package folix.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** One family of line icons, drawn for this app: 24dp, one stroke width, no fills. */
object LightboxIcons {
    internal fun icon(name: String, path: String, mirrored: Boolean = false, filled: String? = null) =
        ImageVector.Builder("Lightbox.$name", 24.dp, 24.dp, 24f, 24f, autoMirror = mirrored).apply {
            if (path.isNotEmpty()) addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Butt,
                strokeLineJoin = StrokeJoin.Miter
            )
            if (filled != null) addPath(pathData = addPathNodes(filled), fill = SolidColor(Color.Black))
        }.build()

    private fun dot(x: Float, y: Float, r: Float) =
        "M${x - r},${y}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0z"

    val Back = icon("Back", "M11,4L3.5,12L11,20M4,12H21", mirrored = true)
    val Close = icon("Close", "M5,5L19,19M19,5L5,19")
    val Search = icon("Search", dot(10.5f, 10.5f, 6.5f) + "M15.5,15.5L21,21")
    val More = icon("More", "", filled = dot(12f, 5f, 1.8f) + dot(12f, 12f, 1.8f) + dot(12f, 19f, 1.8f))
    val Up = icon("Up", "M5,15L12,8L19,15")
    val Down = icon("Down", "M5,9L12,16L19,9")
    val Next = icon("Next", "M9,5L16,12L9,19", mirrored = true)
    val Check = icon("Check", "M5,12.5L9.5,17L19,7.5")
    val Pages = icon("Pages", "M4,3h6.5v8H4zM13.5,3H20v8h-6.5zM4,13.5h6.5V21H4zM13.5,13.5H20V21h-6.5z")
    val Annotate = icon("Annotate", "M4,20L5.2,15.2L16.5,3.9L20.1,7.5L8.8,18.8zM14,6.5L17.5,10")
    val Share = icon("Share", "M12,15V3M7.5,7L12,2.7L16.5,7M5,11v10h14V11")
    val Tools = icon("Tools", "M4,7h16M4,12h16M4,17h10", mirrored = true)
    val RotateLeft = icon("RotateLeft", "M4,9h10a5.5,5.5 0 0,1 0,11H9M8,4.5L3.5,9L8,13.5")
    val RotateRight = icon("RotateRight", "M20,9H10a5.5,5.5 0 0,0 0,11h5M16,4.5L20.5,9L16,13.5")
    val TurnLeft = icon("TurnLeft", "M4.5,12a7.5,7.5 0 1,0 2.5,-5.6L4.5,8.7M4.5,3.7v5h5")
    val TurnRight = icon("TurnRight", "M19.5,12a7.5,7.5 0 1,1 -2.5,-5.6L19.5,8.7M19.5,3.7v5h-5")
    val UpsideDown = icon("UpsideDown", "M4.5,13a7.5,7.5 0 0,1 14.5,-3M19.5,4v6h-6M19.5,14a7.5,7.5 0 0,1 -13,3")
    val Delete = icon("Delete", "M4,6.5h16M9,6V3.5h6V6M6,6.5L7,21h10l1,-14.5")
    val Extract = icon("Extract", "M4,3h10v13H4zM10,20.5h10V8M17,11l3,-3")
    val Reorder = icon("Reorder", "M8,4v16M4.5,16.5L8,20l3.5,-3.5M16,20V4M12.5,7.5L16,4l3.5,3.5")
    val Merge = icon("Merge", "M4,3.5h9v12H4zM11,15.5v5h9v-12h-7")
    val Split = icon("Split", "M4,3h16v7H4zM4,14h16v7H4zM2,12h20")
    val Compress = icon("Compress", "M5,2.5h14v19H5zM12,5.5v4M10,7.8l2,2l2,-2M12,18.5v-4M10,16.2l2,-2l2,2")
    val Crop = icon("Crop", "M7,2v15h15M2,7h15v15")
    val Print = icon("Print", "M7,8V3h10v5M7,17H3.5V8h17v9H17M7,14h10v7H7z")
    val Image = icon("Image", "M3.5,4h17v16h-17zM4,17l5.5,-6l4,4.5l2.5,-2.5l4,4")
    val Text = icon("Text", "M5,5h14M12,5v15M5,5v3M19,5v3")
    val HoldLeft = icon("HoldLeft", "M4,3v18M7.5,7h12M7.5,12h7M7.5,17h10")
    val HoldMiddle = icon("HoldMiddle", "M12,3v2.5M12,18.5v2.5M5,7.5h14M8,12h8M6,16.5h12")
    val HoldRight = icon("HoldRight", "M20,3v18M4.5,7h12M9.5,12h7M6.5,17h10")
    val HoldBoth = icon("HoldBoth", "M3,3v18M21,3v18M6.5,7h11M6.5,12h11M6.5,17h11")
    val EditText = icon("EditText", "M3,5h12M9,5v14M3,5v3M15,5v3M13,20.5l0.8,-3.2l5.6,-5.6l2.4,2.4l-5.6,5.6z")
    val Ocr = icon("Ocr", "M3,8V3h5M16,3h5v5M21,16v5h-5M8,21H3v-5M8,9h8M12,9v7")
    val Invert = icon("Invert", dot(12f, 12f, 8.5f), filled = "M12,3.5a8.5,8.5 0 0,1 0,17z")
    val Sign = icon("Sign", "M5,2.5h14v19H5zM7.5,15.5c2,-5 3,2 4.5,-1s1.5,2 4.5,0M7.5,18.5h9")
    val Form = icon("Form", "M3.5,5h17v5h-17zM3.5,14h17v5h-17zM6.5,7.5h5")
    val Watermark = icon("Watermark", "M12,3c4,5 6,7.5 6,11a6,6 0 0,1 -12,0c0,-3.5 2,-6 6,-11z")
    val PageNumbers = icon("PageNumbers", "M5,2.5h14v19H5zM10.5,17l2,-1.5V20")
    val Flatten = icon("Flatten", "M12,4l9,5l-9,5l-9,-5zM3,14l9,5l9,-5")
    val Lock = icon("Lock", "M5,11h14v10H5zM8,11V7.5a4,4 0 0,1 8,0V11")
    val Unlock = icon("Unlock", "M5,11h14v10H5zM8,11V7.5a4,4 0 0,1 7.5,-2")
    val Info = icon("Info", dot(12f, 12f, 9f) + "M12,11v5.5M12,7v1.5")
    val Repair = icon("Repair", "M5,2.5h14v19H5zM8.5,12.5l2.5,2.5l4.5,-5.5")
    val Pin = icon("Pin", "M8,4H16M9.5,4V10L6.5,14H17.5L14.5,10V4M12,14V21")
    val Pinned = icon("Pinned", "M8,4H16M12,14V21", filled = "M8.6,4H15.4V9.7L19.3,14.9H4.7L8.6,9.7Z")
    val Previous = icon("Previous", "M15,5L8,12L15,19", mirrored = true)
    val Play = icon("Play", "", filled = "M7,4L20,12L7,20z")
    val Pause = icon("Pause", "", filled = "M6,4.5h4.2v15H6zM13.8,4.5H18v15h-4.2z")
    val Speak = icon("Speak", "M3.5,9H8L13,4.5V19.5L8,15H3.5zM16,8.5a5,5 0 0,1 0,7M18.3,5.8a8.8,8.8 0 0,1 0,12.4")
    val Bookmark = icon("Bookmark", "M6,3h12v17.5l-6,-4.8l-6,4.8z")
    val Bookmarked = icon("Bookmarked", "M6,3h12v17.5l-6,-4.8l-6,4.8z", filled = "M6,3h12v17.5l-6,-4.8l-6,4.8z")
    val Sort = icon("Sort", "M4,6h16M4,12h11M4,18h6", mirrored = true)
    val Star = icon("Star", "M12,3.5l2.7,5.5l6,0.9l-4.3,4.2l1,6l-5.4,-2.8l-5.4,2.8l1,-6L3.3,9.9l6,-0.9z")
    val Highlighter = icon("Highlighter", "M9,14L16,3.5L20,6.5L13,17H9zM4,21h13")
    val Eraser = icon("Eraser", "M9,19L3.5,13.5L13,4L20,11L12,19zM8,9L15,16M9,19H20")
    val Note = icon("Note", "M4,4h16v11l-5,5H4zM20,15h-5v5")
    val Redact = icon("Redact", "M4,5h16M4,19h10", filled = "M4,9h16v6H4z")
    val Hand = icon("Hand", "M12,3v18M3,12h18M9.5,5.5L12,3l2.5,2.5M9.5,18.5L12,21l2.5,-2.5M5.5,9.5L3,12l2.5,2.5M18.5,9.5L21,12l-2.5,2.5")
    val Document = icon("Document", "M5,2.5h9.5L19,7v14.5H5zM14,2.5V7.5h5")
    val Underline = icon("Underline", "M7,4v7a5,5 0 0,0 10,0V4M5,20.5h14")
    val Strikethrough = icon("Strikethrough", "M16.5,7.5C16,5 14,4 12,4C9,4 7.3,5.6 7.3,7.7C7.3,9.8 9,10.9 12,12M7,16.2C7.6,18.8 9.6,20 12,20C15,20 16.8,18.4 16.8,16.2C16.8,14.6 15.8,13.4 14,12.6M3.5,12h17")
    val Shapes = icon("Shapes", "M3.5,3.5h11v11h-11z" + dot(15f, 15f, 5.5f))
    val Rectangle = icon("Rectangle", "M3.5,5.5h17v13h-17z")
    val Circle = icon("Circle", dot(12f, 12f, 8.5f))
    val Arrow = icon("Arrow", "M5,19L19,5M9.5,5H19v9.5")
    val Stamp = icon("Stamp", "M9.5,14c0,-3.5 -1.7,-5 -1.7,-7.2a4.2,4.2 0 0,1 8.4,0c0,2.2 -1.7,3.7 -1.7,7.2M4.5,14h15v4h-15zM4.5,21.2h15")
    val UpDown = icon("UpDown", "M6,9.5L12,3.5L18,9.5M6,14.5L12,20.5L18,14.5")
    val Minus = icon("Minus", "M4,12h16")
    val Phone = icon("Phone", "M7,2.5h10v19h-10zM10.5,18.5h3")
    val Folder = icon("Folder", "M3,5h6.5l2,2.5H21V19.5H3z")
    val Plus = icon("Plus", "M12,4v16M4,12h16")
    val Settings = icon("Settings", "M3,7h9M17.5,7H21M3,17h3.5M12,17h9" + dot(14.8f, 7f, 2.7f) + dot(9.2f, 17f, 2.7f))
    val Scan = icon("Scan", "M4,8.5V4h4.5M15.5,4H20v4.5M20,15.5V20h-4.5M8.5,20H4v-4.5M7.5,12h9")
    val Word = icon("Word", "M5,2.5h9.5L19,7v14.5H5zM14,2.5V7.5h5M8.5,12h7M8.5,16h7")
    val Web = icon("Web", dot(12f, 12f, 9f) + "M3,12h18M12,3c-5,5.5 -5,12.5 0,18c5,-5.5 5,-12.5 0,-18")
    val Resize = icon("Resize", "M3.5,3.5h17v17h-17zM8,16l8,-8M11,8h5v5M8,11v5h5")
    val Swap = icon("Swap", "M4,8h15M15.5,4.5L19,8l-3.5,3.5M20,16H5M8.5,12.5L5,16l3.5,3.5")
    val Hide = icon("Hide", "M3,12c5,-7 13,-7 18,0c-5,7 -13,7 -18,0zM5,4L19,20")
    val ListRows = icon("ListRows", "M4,5.5h16M4,12h16M4,18.5h16", mirrored = true)
    val Undo = RotateLeft
    val Redo = RotateRight
    val LineWidth = icon("LineWidth", "M4,6h16", filled = "M4,10h16v3H4zM4,16h16v5H4z")
    val Copy = icon("Copy", "M4,4h11v11H4zM9,15v5h11V9h-5")
    val Save = icon("Save", "M12,3v12M7.5,10.5L12,15l4.5,-4.5M4,20h16")
}

/** Only windows need these. */
val ShowIcon = LightboxIcons.icon("Show", "M3,12c5,-7 13,-7 18,0c-5,7 -13,7 -18,0zM9.4,12a2.6,2.6 0 1,0 5.2,0a2.6,2.6 0 1,0 -5.2,0")
val StarredIcon = LightboxIcons.icon("Starred", "", filled = "M12,3l2.8,5.8l6.4,0.9l-4.6,4.4l1.1,6.3L12,17.4l-5.7,3l1.1,-6.3L2.8,9.7l6.4,-0.9z")
val PanelIcon = LightboxIcons.icon("Panel", "M3.5,4.5h17v15h-17zM9.5,4.5v15")
val HandIcon = LightboxIcons.icon("Pick", "M5.5,3L18.5,13.2L12.6,14L9.6,19.8z")
val LineIcon = LightboxIcons.icon("Line", "M4,20L20,4")
val ScrollIcon = LightboxIcons.icon("Scroll", "M6,2v7h12V2M6,22v-8h12v8")
val FitIcon = LightboxIcons.icon("Fit", "M7,4h10v16H7zM3,8v8M21,8v8")
val FullIcon = LightboxIcons.icon("Full", "M4,9.5V4h5.5M14.5,4H20v5.5M20,14.5V20h-5.5M9.5,20H4v-5.5")
val GreyIcon = LightboxIcons.icon("Grey", "M4,4h16v16H4z", filled = "M4,20L20,4V20z")
val StraightIcon = LightboxIcons.icon("Straight", "M7.5,3.5l13,3.5l-4,14l-13,-3.5zM8.6,9l7,1.9M7.5,13l7,1.9")
val HalveIcon = LightboxIcons.icon("Halve", "M2.5,5H10v14H2.5M21.5,5H14v14h7.5M12,2.5v3M12,8v3M12,13.5v3M12,19v3")
val CompareIcon = LightboxIcons.icon("Compare", "M3,4.5h8v15H3zM13,4.5h8v15h-8zM15,9h4M15,12.5h4M5,9h4", filled = "M5,11.5h4v2H5z")
val TwoIcon = LightboxIcons.icon("Two", "M3,4.5h8v15H3zM13,4.5h8v15h-8z")
