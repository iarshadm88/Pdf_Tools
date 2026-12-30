package com.yourname.pdftoolkit.ui.viewer

/** Links in a PDF that lead out of it. */
internal object WebLinks {
    private val SCHEMES = setOf("http", "https", "mailto", "tel")

    /** The address behind a link, or null if it is none that is safe to hand on: a PDF must not start other things on the phone. */
    fun address(uri: String?): String? {
        val text = uri?.filterNot { it.isISOControl() || it.isWhitespace() }?.takeIf { it.length in 4..4000 } ?: return null
        val scheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*):(?![0-9]+(/|$))").find(text)?.groupValues?.get(1)?.lowercase()
        return when {
            scheme in SCHEMES -> scheme + text.substring(scheme!!.length)
            scheme != null -> null
            // Many PDFs leave the beginning out.
            Regex("^[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+([:/?#].*)?$").matches(text) -> "https://$text"
            else -> null
        }
    }
}
