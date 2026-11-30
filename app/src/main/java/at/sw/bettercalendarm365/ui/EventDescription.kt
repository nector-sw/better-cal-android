package at.sw.bettercalendarm365.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import android.text.style.URLSpan
import android.text.util.Linkify
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextDecoration
import at.sw.bettercalendarm365.R

private val footer = Regex(
    """(?im)^\h*(?:_{6,}\h*$|Microsoft Teams\h*(?:$|(?:Need help\?|Benötigen Sie Hilfe\?|Besprechung beitreten|Join the meeting).*))"""
)

internal fun bodyPreview(body: String): String {
    val beforeFooter = footer.find(body)?.let { body.substring(0, it.range.first) } ?: body
    val clean = beforeFooter.trim().replace("\r\n", "\n")
    val excerpt = clean.lineSequence().take(8).joinToString("\n").take(600).trimEnd()
    return if (excerpt.length < clean.length && excerpt.isNotEmpty()) "$excerpt…" else excerpt
}

internal data class BodyLink(val start: Int, val end: Int, val uri: Uri)

internal fun bodyLinks(text: String): List<BodyLink> {
    val spans = SpannableString(text)
    Linkify.addLinks(spans, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES or Linkify.PHONE_NUMBERS)
    return spans.getSpans(0, spans.length, URLSpan::class.java).mapNotNull { span ->
        val uri = Uri.parse(span.url)
        if (uri.scheme in setOf("https", "http", "mailto", "tel"))
            BodyLink(spans.getSpanStart(span), spans.getSpanEnd(span), uri)
        else null
    }
}

private fun openBodyLink(context: Context, uri: Uri) {
    val action = when (uri.scheme) {
        "tel" -> Intent.ACTION_DIAL
        "mailto" -> Intent.ACTION_SENDTO
        else -> Intent.ACTION_VIEW
    }
    try { context.startActivity(Intent(action, uri)) }
    catch (_: android.content.ActivityNotFoundException) {
        Toast.makeText(context, R.string.link_unavailable, Toast.LENGTH_SHORT).show()
    }
}

@Composable internal fun EventDescription(body: String) {
    val preview = remember(body) { bodyPreview(body) }
    var expanded by rememberSaveable(body) { mutableStateOf(false) }
    val text = if (expanded) body else preview
    val color = MaterialTheme.colorScheme.primary
    val context = LocalContext.current
    val annotated = remember(text, context, color) {
        buildAnnotatedString {
            append(text)
            val styles = TextLinkStyles(style = SpanStyle(color = color, textDecoration = TextDecoration.Underline))
            bodyLinks(text).forEach { link ->
                addLink(LinkAnnotation.Clickable(link.uri.toString(), styles) { openBodyLink(context, link.uri) }, link.start, link.end)
            }
        }
    }
    Column {
        Text(stringResource(R.string.description), style = MaterialTheme.typography.labelLarge, color = color)
        if (text.isNotEmpty()) SelectionContainer { Text(annotated, style = MaterialTheme.typography.bodyLarge) }
        if (preview != body.trim().replace("\r\n", "\n")) TextButton({ expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.detail_less else R.string.detail_more))
        }
    }
}
