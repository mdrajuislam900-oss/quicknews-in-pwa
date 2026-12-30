package com.example.ui.utils

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.MainActivity
import com.example.R
import com.example.data.model.NewsArticle

fun shareToWhatsApp(context: Context, article: NewsArticle) {
    val shareText = buildString {
        append("*${article.title}*\n")
        append("Source: ${article.source} • ${article.category.displayLabel}\n")
        if (article.url.isNotBlank()) {
            append("\nRead more: ${article.url}\n")
        }
        append("\nShared via QuickNews IN")
    }

    val whatsAppIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        setPackage("com.whatsapp")
        putExtra(Intent.EXTRA_TEXT, shareText)
    }

    try {
        context.startActivity(whatsAppIntent)
    } catch (_: ActivityNotFoundException) {
        val fallback = Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, article.title)
                putExtra(Intent.EXTRA_TEXT, shareText)
            },
            "Share story"
        )
        runCatching { context.startActivity(fallback) }
    }
}

fun openExternalUrl(context: Context, url: String) {
    if (url.isBlank()) return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }
}

fun sendContactEmail(context: Context, email: String, subject: String) {
    val intent = Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("mailto:$email?subject=${Uri.encode(subject)}")
    }
    runCatching { context.startActivity(intent) }
}

fun requestPinHomeShortcut(context: Context): String {
    return if (ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
        val shortcutIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
        }
        val shortcut = ShortcutInfoCompat.Builder(context, "quicknews_in_home")
            .setShortLabel("QuickNews IN")
            .setLongLabel("QuickNews IN — India Headlines")
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(shortcutIntent)
            .build()
        val pinned = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        if (pinned) "Pin request sent to your launcher!" else "Already on your home screen."
    } else {
        "QuickNews IN is installed as a native Android app."
    }
}
