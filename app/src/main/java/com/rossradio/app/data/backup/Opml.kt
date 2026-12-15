package com.rossradio.app.data.backup

import android.util.Xml
import com.rossradio.app.data.db.PodcastEntity
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream

/** OPML: the standard file podcast apps use to move subscriptions between them. */
object Opml {

    fun export(podcasts: List<PodcastEntity>): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<opml version="2.0">""")
        appendLine("""  <head><title>RossRadio podcasts</title></head>""")
        appendLine("""  <body>""")
        podcasts.forEach { p ->
            appendLine("""    <outline type="rss" text="${esc(p.title)}" title="${esc(p.title)}" xmlUrl="${esc(p.feedUrl)}" />""")
        }
        appendLine("""  </body>""")
        appendLine("""</opml>""")
    }

    /** (title, feed address) of every feed in the file, nested folders included. */
    fun parse(input: InputStream): List<Pair<String, String>> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)
        val found = mutableListOf<Pair<String, String>>()
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType != XmlPullParser.START_TAG || !p.name.equals("outline", ignoreCase = true)) continue
            val url = (0 until p.attributeCount)
                .firstOrNull { p.getAttributeName(it).equals("xmlUrl", ignoreCase = true) }
                ?.let { p.getAttributeValue(it) }
                ?.trim()
                ?.takeIf { it.startsWith("http") }
                ?: continue
            val title = p.getAttributeValue(null, "title") ?: p.getAttributeValue(null, "text") ?: "Podcast"
            found += title.trim() to url
        }
        return found.distinctBy { it.second }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
}
