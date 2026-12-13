// Port of Shared/OSMModels/OsmXmlGenerator.swift

package app.kwi.osm

import app.kwi.util.RichRun
import app.kwi.util.RichText
import app.kwi.util.XmlDocument
import app.kwi.util.XmlElement
import app.kwi.util.removingDuplicatedItems
import app.kwi.util.tr
import app.kwi.util.trf

object OsmXmlGenerator {
    // MARK: Changeset Metadata XML

    /** Creates the changeset XML (but not the changeset data XML) */
    fun createXml(type: String, tags: Map<String, String>): XmlDocument {
        val root = XmlElement("osm")
        val typeElement = XmlElement(type)
        root.addChild(typeElement)
        for ((key, value) in tags) {
            typeElement.addChild(XmlElement("tag").setAttribute("k", key).setAttribute("v", value))
        }
        return XmlDocument(root)
    }

    // MARK: Changeset Payload XML

    fun element(obj: OsmBaseObject): XmlElement = XmlElement(obj.osmType.string)
        .setAttribute("id", obj.ident.toString())
        .setAttribute("timestamp", obj.timestamp)
        .setAttribute("version", obj.version.toString())

    fun addTags(obj: OsmBaseObject, element: XmlElement) {
        for ((key, value) in obj.tags) {
            element.addChild(XmlElement("tag").setAttribute("k", key).setAttribute("v", value))
        }
    }

    fun createXmlFor(objects: Iterable<OsmBaseObject>, generator: String): XmlDocument? = createXmlFor(
        objects.filterIsInstance<OsmNode>(),
        objects.filterIsInstance<OsmWay>(),
        objects.filterIsInstance<OsmRelation>(),
        generator,
    )

    fun createXmlFor(
        nodes: Iterable<OsmNode>,
        ways: Iterable<OsmWay>,
        relations: Iterable<OsmRelation>,
        generator: String,
    ): XmlDocument? {
        val createNode = XmlElement("create")
        val modifyNode = XmlElement("modify")
        val deleteNode = XmlElement("delete")
        val createWay = XmlElement("create")
        val modifyWay = XmlElement("modify")
        val deleteWay = XmlElement("delete")
        val createRelation = XmlElement("create")
        val modifyRelation = XmlElement("modify")
        val deleteRelation = XmlElement("delete")
        for (d in listOf(deleteNode, deleteWay, deleteRelation)) d.setAttribute("if-unused", "yes")

        for (node in nodes) {
            if (node.deleted && node.ident > 0) {
                deleteNode.addChild(element(node))
            } else if (node.isModified && !node.deleted) {
                val e = element(node)
                e.setAttribute("lat", node.latLon.lat.toString())
                e.setAttribute("lon", node.latLon.lon.toString())
                addTags(node, e)
                if (node.ident < 0) createNode.addChild(e) else modifyNode.addChild(e)
            }
        }

        for (way in ways) {
            if (way.deleted && way.ident > 0) {
                deleteWay.addChild(element(way))
                for (node in way.nodes) deleteWay.addChild(element(node))
            } else if (way.isModified && !way.deleted) {
                val e = element(way)
                for (node in way.nodes.removingDuplicatedItems()) {
                    e.addChild(XmlElement("nd").setAttribute("ref", node.ident.toString()))
                }
                addTags(way, e)
                if (way.ident < 0) createWay.addChild(e) else modifyWay.addChild(e)
            }
        }

        for (relation in relations) {
            if (relation.deleted && relation.ident > 0) {
                deleteRelation.addChild(element(relation))
            } else if (relation.isModified && !relation.deleted) {
                val e = element(relation)
                for (member in relation.members) {
                    e.addChild(
                        XmlElement("member")
                            .setAttribute("type", member.type.string)
                            .setAttribute("ref", member.ref.toString())
                            .setAttribute("role", member.role ?: ""),
                    )
                }
                addTags(relation, e)
                if (relation.ident < 0) createRelation.addChild(e) else modifyRelation.addChild(e)
            }
        }

        val root = XmlElement("osmChange").setAttribute("generator", generator).setAttribute("version", "0.6")
        for (e in listOf(createNode, createWay, createRelation, modifyNode, modifyWay, modifyRelation, deleteRelation, deleteWay, deleteNode)) {
            if (e.childCount > 0) root.addChild(e)
        }
        if (root.childCount == 0) return null
        return XmlDocument(root)
    }

    // MARK: Pretty print changeset

    private fun updateWithTag(string: RichText, tag: XmlElement) {
        string.append(RichRun("\t\t${tag.attribute("k") ?: ""} = ${tag.attribute("v") ?: ""}\n", small = true))
    }

    private fun updateWithMember(string: RichText, tag: XmlElement) {
        string.append(
            RichRun("\t\t${tag.attribute("type") ?: ""} ${tag.attribute("ref") ?: ""}: \"${tag.attribute("role") ?: ""}\"\n", small = true),
        )
    }

    private fun updateWithNode(string: RichText, node: XmlElement, primary: Map<Long, String>, parentWayNames: Map<Long, String>) {
        val nodeName = node.attribute("id")
        val ident = nodeName?.toLongOrNull()
        val desc = ident?.let { primary[it] }
        if (desc != null) {
            string.append(RichRun("\t$desc ", bold = true))
            string.append(RichRun("— Node "))
            string.append(RichRun(nodeName, link = "n$nodeName"))
        } else {
            string.append(RichRun("\tNode "))
            string.append(RichRun(nodeName ?: "", link = "n${nodeName ?: ""}"))
            val parentWay = ident?.let { parentWayNames[it] }
            if (parentWay != null) string.append(RichRun(" (in $parentWay)"))
        }
        string.append("\n")
        for (tag in node.children) if (tag.name == "tag") updateWithTag(string, tag)
    }

    private fun updateWithWay(string: RichText, way: XmlElement, primary: Map<Long, String>) {
        val nodeCount = way.children.count { it.name == "nd" }
        val wayName = way.attribute("id")
        val ident = wayName?.toLongOrNull()
        val nodeCountStr = trf(" (%d nodes)\n", nodeCount)
        val desc = ident?.let { primary[it] }
        if (desc != null) {
            string.append(RichRun("\t$desc ", bold = true))
            string.append(RichRun("— Way "))
        } else {
            string.append(RichRun(tr("\tWay ")))
        }
        string.append(RichRun(wayName ?: "", link = "w${wayName ?: ""}"))
        string.append(RichRun(nodeCountStr))
        for (tag in way.children) if (tag.name == "tag") updateWithTag(string, tag)
    }

    private fun updateWithRelation(string: RichText, relation: XmlElement, primary: Map<Long, String>) {
        val memberCount = relation.children.count { it.name == "member" }
        val relationName = relation.attribute("id")
        val ident = relationName?.toLongOrNull()
        val memberCountStr = trf(" (%d members)\n", memberCount)
        val desc = ident?.let { primary[it] }
        if (desc != null) {
            string.append(RichRun("\t$desc ", bold = true))
            string.append(RichRun("— Relation "))
        } else {
            string.append(RichRun(tr("\tRelation ")))
        }
        string.append(RichRun(relationName ?: "", link = "r${relationName ?: ""}"))
        string.append(RichRun(memberCountStr))
        for (tag in relation.children) {
            if (tag.name == "tag") updateWithTag(string, tag) else if (tag.name == "member") updateWithMember(string, tag)
        }
    }

    private fun updateWithHeader(
        string: RichText,
        header: String,
        objects: List<XmlElement>,
        primary: Map<Long, String>,
        parentWayNames: Map<Long, String>,
    ) {
        if (objects.isEmpty()) return
        string.append(RichRun(header, headline = true))
        for (obj in objects) {
            when (obj.name) {
                "node" -> updateWithNode(string, obj, primary, parentWayNames)
                "way" -> updateWithWay(string, obj, primary)
                "relation" -> updateWithRelation(string, obj, primary)
            }
        }
    }

    /** Counts the nodes, ways, and relations present in an osmChange document. */
    fun objectCounts(doc: XmlDocument): Triple<Int, Int, Int> {
        var nodes = 0
        var ways = 0
        var relations = 0
        val root = doc.rootElement()
        val sections = root.elements("create") + root.elements("modify") + root.elements("delete")
        for (section in sections) {
            for (child in section.children) {
                when (child.name) {
                    "node" -> nodes += 1
                    "way" -> ways += 1
                    "relation" -> relations += 1
                }
            }
        }
        return Triple(nodes, ways, relations)
    }

    /** Converts an XML document to rich text suitable for the Upload view. */
    fun attributedStringForXML(
        doc: XmlDocument,
        primaryDescriptions: Map<Long, String> = emptyMap(),
        parentWayNames: Map<Long, String> = emptyMap(),
    ): RichText {
        val string = RichText()
        val root = doc.rootElement()
        for (d in root.elements("delete")) updateWithHeader(string, tr("Delete\n"), d.children, primaryDescriptions, parentWayNames)
        for (c in root.elements("create")) updateWithHeader(string, tr("Create\n"), c.children, primaryDescriptions, parentWayNames)
        for (m in root.elements("modify")) updateWithHeader(string, tr("Modify\n"), m.children, primaryDescriptions, parentWayNames)
        return string
    }
}
