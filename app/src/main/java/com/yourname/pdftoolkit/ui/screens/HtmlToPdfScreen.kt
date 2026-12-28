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

private val BASIC_PAGE = """
<!DOCTYPE html>
<html>
<head>
    <title>My Document</title>
    <style>
        body { font-family: Arial, sans-serif; padding: 20px; }
        h1 { color: #333; }
    </style>
</head>
<body>
    <h1>Document Title</h1>
    <p>Your content here...</p>
</body>
</html>
""".trim()

private val INVOICE_PAGE get() = """
<!DOCTYPE html>
<html>
<head>
    <title>Invoice</title>
    <style>
        body { font-family: Arial; padding: 20px; }
        .header { text-align: center; margin-bottom: 30px; }
        table { width: 100%; border-collapse: collapse; }
        th, td { border: 1px solid #ddd; padding: 8px; text-align: left; }
        th { background: #f4f4f4; }
        .total { font-weight: bold; text-align: right; margin-top: 20px; }
    </style>
</head>
<body>
    <div class="header">
        <h1>INVOICE</h1>
        <p>Invoice #: 001</p>
        <p>Date: ${java.time.LocalDate.now()}</p>
    </div>
    <table>
        <tr><th>Item</th><th>Qty</th><th>Price</th></tr>
        <tr><td>Service</td><td>1</td><td>\u20B9100.00</td></tr>
    </table>
    <p class="total">Total: \u20B9100.00</p>
</body>
</html>
""".trim()

/** Makes a PDF of a web page, or of HTML that is typed or pasted. */
@Composable
fun HtmlToPdfScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val title = stringResource(R.string.tool_html_to_pdf)
    val run = rememberToolRun()
    val canLoad = com.yourname.pdftoolkit.BuildConfig.HAS_NETWORK_URL_TO_PDF
    var isAddress by remember { mutableStateOf(canLoad) }
    var address by remember { mutableStateOf("") }
    var html by remember { mutableStateOf("") }
    // People type "example.com", not what goes in front of it.
    val url = address.trim().let { if (it.isEmpty() || "://" in it) it else "https://$it" }
    val host = Uri.parse(url).host?.takeIf { url.startsWith("http://") || url.startsWith("https://") }
    val isReady = if (isAddress) host != null && "." in host else html.isNotBlank()
    ToolPage(title, onNavigateBack, bottom = {
        ToolAction(run, stringResource(R.string.html_save), stringResource(if (isAddress) R.string.html_loading else R.string.html_working), enabled = isReady) {
            val name = if (isAddress) host.orEmpty().removePrefix("www.") else context.getString(R.string.html_name)
            run.save("$name.pdf", if (isAddress) url else name, OperationType.HTML_TO_PDF) { output, onProgress ->
                val result = output.outputStream().use {
                    if (isAddress) HtmlToPdfConverter().convertUrlToPdf(context, url, it, onProgress = onProgress)
                    else HtmlToPdfConverter().convertHtmlToPdf(context, html, it, onProgress = onProgress)
                }.getOrElse { throw ToolProblem(context.getString(if (isAddress) R.string.html_not_loaded else R.string.viewer_failed)) }
                context.resources.getQuantityString(R.plurals.pages_made, result.pageCount, result.pageCount)
            }
        }
    }) {
        if (canLoad) Segments(listOf(true to stringResource(R.string.html_from_url), false to stringResource(R.string.html_from_html)), isAddress, { isAddress = it })
        ToolCard {
            if (isAddress) OutlinedTextField(
                address, { address = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.html_website_url)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), shape = RoundedCornerShape(16.dp)
            ) else {
                OutlinedTextField(
                    html, { html = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.html_content_label)) }, minLines = 8, maxLines = 15,
                    shape = RoundedCornerShape(16.dp)
                )
                Text(stringResource(R.string.html_start_with), style = MaterialTheme.typography.titleSmall)
                Row {
                    QuietButton(stringResource(R.string.html_basic_template), { html = BASIC_PAGE })
                    QuietButton(stringResource(R.string.html_invoice_template), { html = INVOICE_PAGE })
                }
            }
        }
        ToolNote(stringResource(if (isAddress) R.string.html_url_note else R.string.html_note))
    }
    ToolOutcome(run, stringResource(R.string.html_done))
}
