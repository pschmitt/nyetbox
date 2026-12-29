package dev.pschmitt.nyetbox.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import dev.pschmitt.nyetbox.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Opens [url] in whatever app handles it, and says so if there is none. Links come from user input
 * and NetBox fields, so they may have no usable scheme, and a device may have no browser (NBC-523).
 */
fun Context.openLink(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        showNoAppFor(url)
    } catch (_: SecurityException) {
        // The only match is an activity that other apps may not start.
        showNoAppFor(url)
    }
}

private fun Context.showNoAppFor(url: String) {
    Toast.makeText(this, getString(R.string.common_no_app_found_to_open, url), Toast.LENGTH_LONG)
        .show()
}

private val HttpScheme = Regex("^https?:", RegexOption.IGNORE_CASE)

/**
 * The page with the user's API tokens on the NetBox at [baseUrl], as typed on the login screen.
 * Without a scheme it is taken as https. Null if it is not a web address.
 */
internal fun apiTokensUrl(baseUrl: String): String? {
    val typed = baseUrl.trim()
    val address =
        if (HttpScheme.containsMatchIn(typed) || "://" in typed) typed else "https://$typed"
    return address
        .toHttpUrlOrNull()
        ?.newBuilder()
        ?.query(null)
        ?.fragment(null)
        ?.addPathSegments("user/api-tokens/")
        ?.build()
        ?.toString()
}
