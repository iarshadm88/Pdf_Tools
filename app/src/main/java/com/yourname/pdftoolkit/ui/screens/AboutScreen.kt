package com.yourname.pdftoolkit.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourname.pdftoolkit.BuildConfig
import com.yourname.pdftoolkit.R
import com.yourname.pdftoolkit.ui.components.LicensesDialog
import com.yourname.pdftoolkit.ui.components.ToolCard
import com.yourname.pdftoolkit.ui.components.ToolTopBar
import com.yourname.pdftoolkit.ui.design.LightboxIcons
import com.yourname.pdftoolkit.ui.design.PillButton
import com.yourname.pdftoolkit.ui.theme.Lightbox

/** What Folix is, who made it, and what it is built on. */
@Composable
fun AboutScreen(onBack: () -> Unit) = CompositionLocalProvider(LocalContentColor provides Lightbox.colors.ink) {
    var licences by remember { mutableStateOf(false) }
    var news by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(
        Modifier.fillMaxSize().background(Lightbox.colors.ground).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ToolTopBar(stringResource(R.string.settings_about_title), onBack)
        Column(
            Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // The app's icon, cut the way launchers cut it: the drawing is larger than what shows.
            Box(
                Modifier.padding(top = 12.dp).size(112.dp).clip(RoundedCornerShape(30.dp))
                    .background(colorResource(R.color.ic_launcher_background)),
                Alignment.Center
            ) { Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(168.dp)) }
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.about_by), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted
            )
            Text(
                stringResource(R.string.about_what), style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
            )
            ToolCard {
                Point(LightboxIcons.Document, R.string.about_read, R.string.about_read_text)
                Point(LightboxIcons.EditText, R.string.about_change, R.string.about_change_text)
                Point(LightboxIcons.Scan, R.string.about_make, R.string.about_make_text)
            }
            ToolCard { Point(LightboxIcons.Lock, R.string.about_private, R.string.about_private_text) }
            ToolCard(stringResource(R.string.about_thanks)) {
                Text(stringResource(R.string.about_thanks_text), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
            }
            PillButton(LightboxIcons.Info, stringResource(R.string.about_news), { news = true }, Modifier.fillMaxWidth())
            PillButton(LightboxIcons.ListRows, stringResource(R.string.settings_licenses), { licences = true }, Modifier.fillMaxWidth())
            PillButton(LightboxIcons.Web, stringResource(R.string.about_source), {
                try {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SOURCE)))
                } catch (e: android.content.ActivityNotFoundException) {
                    android.widget.Toast.makeText(context, SOURCE, android.widget.Toast.LENGTH_LONG).show()
                }
            }, Modifier.fillMaxWidth())
            PillButton(LightboxIcons.Copy, stringResource(R.string.about_copy), {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(versionDetails()))
                android.widget.Toast.makeText(context, R.string.about_copied, android.widget.Toast.LENGTH_SHORT).show()
            }, Modifier.fillMaxWidth())
            Text(stringResource(R.string.about_copyright), style = MaterialTheme.typography.bodySmall, color = Lightbox.colors.muted, textAlign = TextAlign.Center)
        }
    }
    if (news) com.yourname.pdftoolkit.ui.design.LightboxDialog(stringResource(R.string.about_news_title, BuildConfig.VERSION_NAME), { news = false }, stringResource(R.string.action_close), { news = false }) {
        Text(stringResource(R.string.about_news_text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.verticalScroll(rememberScrollState()))
    }
    if (licences) LicensesDialog(onDismiss = { licences = false })
}

private const val SOURCE = "https://github.com/iarshadm88/Pdf_Tools"

/** Nothing in here says who somebody is or what they opened. */
internal fun versionDetails() = "Folix ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nAndroid ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"

@Composable
private fun Point(icon: ImageVector, title: Int, text: Int) = Row(
    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)
) {
    Icon(icon, null, Modifier.padding(top = 2.dp))
    Column(Modifier.weight(1f)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = Lightbox.colors.muted)
    }
}
