// Minimal XML DOM used in place of KissXML (DDXMLDocument/DDXMLElement).

package app.kwi.util

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

class XmlElement(var name: String) {
    val attributes = LinkedHashMap<String, String>()
    val children = ArrayList<XmlElement>()
    var text: String = ""

    val childCount get() = children.size

    fun addChild(child: XmlElement): XmlElement {
        children.add(child)
        return this
    }

    fun setAttribute(name: String, value: String): XmlElement {
        attributes[name] = value
        return this
    }

    fun attribute(name: String): String? = attributes[name]

    fun elements(forName: String): List<XmlElement> = children.filter { it.name == forName }

    fun element(forName: String): XmlElement? = children.firstOrNull { it.name == forName }

    /** Concatenated text of this element and descendants */
    fun stringValue(): String = if (children.isEmpty()) text else text + children.joinToString("") { it.stringValue() }

    fun xmlString(pretty: Boolean = false, indent: String = ""): String {
        val sb = StringBuilder()
        write(sb, pretty, indent)
        return sb.toString()
    }

    private fun write(sb: StringBuilder, pretty: Boolean, indent: String) {
        if (pretty) sb.append(indent)
        sb.append('<').append(name)
        for ((k, v) in attributes) sb.append(' ').append(k).append("=\"").append(escape(v)).append('"')
        if (children.isEmpty() && text.isEmpty()) {
            sb.append("/>")
            if (pretty) sb.append('\n')
            return
        }
        sb.append('>')
        sb.append(escape(text))
        if (children.isNotEmpty()) {
            if (pretty) sb.append('\n')
            for (c in children) c.write(sb, pretty, "$indent  ")
            if (pretty) sb.append(indent)
        }
        sb.append("</").append(name).append('>')
        if (pretty) sb.append('\n')
    }

    companion object {
        fun escape(s: String): String {
            val sb = StringBuilder(s.length)
            for (c in s) {
                when (c) {
                    '&' -> sb.append("&amp;")
                    '<' -> sb.append("&lt;")
                    '>' -> sb.append("&gt;")
                    '"' -> sb.append("&quot;")
                    '\'' -> sb.append("&apos;")
                    '\n' -> sb.append("&#10;")
                    '\r' -> sb.append("&#13;")
                    '\t' -> sb.append("&#9;")
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }
    }
}

class XmlDocument(val root: XmlElement) {
    fun rootElement() = root

    fun xmlString(pretty: Boolean = false): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + (if (pretty) "\n" else "") + root.xmlString(pretty)

    fun xmlData(): ByteArray = xmlString().toByteArray(Charsets.UTF_8)

    companion object {
        fun parse(data: ByteArray): XmlDocument = parse(data.inputStream())

        fun parse(text: String): XmlDocument = parse(text.toByteArray(Charsets.UTF_8))

        fun parse(stream: InputStream): XmlDocument {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            val doc = factory.newDocumentBuilder().parse(stream)
            return XmlDocument(convert(doc.documentElement))
        }

        private fun convert(e: Element): XmlElement {
            val x = XmlElement(e.tagName)
            val attrs = e.attributes
            for (i in 0 until attrs.length) {
                val a = attrs.item(i)
                x.attributes[a.nodeName] = a.nodeValue
            }
            val text = StringBuilder()
            val nodes = e.childNodes
            for (i in 0 until nodes.length) {
                val n = nodes.item(i)
                when (n.nodeType) {
                    Node.ELEMENT_NODE -> x.children.add(convert(n as Element))
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> text.append(n.nodeValue)
                }
            }
            x.text = if (x.children.isEmpty()) text.toString() else text.toString().trim()
            return x
        }
    }
}

/** Replacement for NSAttributedString in non-UI code: a list of styled runs. */
data class RichRun(
    val text: String,
    val bold: Boolean = false,
    val headline: Boolean = false,
    val link: String? = null,
    val small: Boolean = false,
)

class RichText {
    val runs = ArrayList<RichRun>()
    fun append(run: RichRun): RichText {
        runs.add(run)
        return this
    }

    fun append(text: String) = append(RichRun(text))
    val string: String get() = runs.joinToString("") { it.text }
}
