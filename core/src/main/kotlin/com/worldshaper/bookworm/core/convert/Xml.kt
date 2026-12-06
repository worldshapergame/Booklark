package com.worldshaper.bookworm.core.convert

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** XML reading for the converters: namespace-aware DOM, with external entities refused. */
internal object Xml {
    fun parse(bytes: ByteArray): Document {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        f.isExpandEntityReferences = false
        for ((feature, on) in listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
        )) runCatching { f.setFeature(feature, on) }
        return f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    }

    val Element.kids: List<Element>
        get() {
            val out = ArrayList<Element>()
            var n = firstChild
            while (n != null) { if (n.nodeType == Node.ELEMENT_NODE) out += n as Element; n = n.nextSibling }
            return out
        }

    val Element.name: String get() = localName ?: nodeName.substringAfter(':')

    fun Element.child(name: String): Element? = kids.firstOrNull { it.name == name }

    /** Every descendant called [name], in document order. */
    fun Element.descendants(name: String): List<Element> {
        val out = ArrayList<Element>()
        fun walk(e: Element) { for (k in e.kids) { if (k.name == name) out += k; walk(k) } }
        walk(this)
        return out
    }

    /** An attribute by local name, whatever its namespace prefix. */
    fun Element.at(name: String): String? {
        val a = attributes
        for (i in 0 until a.length) {
            val n = a.item(i)
            if ((n.localName ?: n.nodeName.substringAfter(':')) == name) return n.nodeValue
        }
        return null
    }
}

/** Reads entries of a zip-based document. */
internal class ZipReader(file: java.io.File) : AutoCloseable {
    private val zip = ZipFile(file)
    fun bytes(name: String): ByteArray? = zip.getEntry(name.removePrefix("/"))?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
    fun xml(name: String): Document? = bytes(name)?.let { runCatching { Xml.parse(it) }.getOrNull() }
    override fun close() = zip.close()
}
