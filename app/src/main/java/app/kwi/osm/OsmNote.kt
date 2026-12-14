// Port of Shared/MapMarkers/OsmNote.swift

package app.kwi.osm

import app.kwi.util.Http
import app.kwi.util.LatLon
import app.kwi.util.OSMRect
import app.kwi.util.XmlDocument
import app.kwi.util.XmlElement
import app.kwi.util.appendingPathComponent
import app.kwi.util.appendingQueryItems
import app.kwi.util.tr

class OsmNote private constructor(
    val noteId: Long,
    /** "open", "closed", etc. */
    val status: String,
    val dateCreated: String,
    val comments: List<Comment>,
    val latLon: LatLon,
) {
    class NoteError(message: String) : Exception(message) {
        companion object {
            val parseError get() = NoteError(tr("Could not parse note"))
            val updateError get() = NoteError(tr("Update Error"))
        }
    }

    class Comment(val date: String, val action: String, val text: String, val user: String) {
        override fun toString() = "$action: $text"
    }

    /** A new note that hasn't been uploaded yet */
    constructor(latLon: LatLon) : this(0, "", "", emptyList(), latLon)

    enum class UploadAction { comment, close }

    suspend fun upload(action: UploadAction, comment: String): OsmNote {
        val relativeUrl: String
        val query: Map<String, String>
        when {
            comments.isEmpty() -> {
                relativeUrl = "api/0.6/notes"
                query = linkedMapOf("lat" to "${latLon.lat}", "lon" to "${latLon.lon}", "text" to comment)
            }
            action == UploadAction.close -> {
                relativeUrl = "api/0.6/notes/$noteId/close"
                query = mapOf("text" to comment)
            }
            else -> {
                relativeUrl = "api/0.6/notes/$noteId/comment"
                query = mapOf("text" to comment)
            }
        }
        val data = OSM_SERVER.putRequest(relativeUrl, query, "POST", null)
        val doc = try {
            XmlDocument.parse(data)
        } catch (_: Exception) {
            throw NoteError.updateError
        }
        return doc.rootElement().elements("note").firstOrNull()?.let { fromXml(it) } ?: throw NoteError.updateError
    }

    companion object {
        fun fromXml(e: XmlElement): OsmNote? {
            val lat = e.attribute("lat")?.toDoubleOrNull() ?: return null
            val lon = e.attribute("lon")?.toDoubleOrNull() ?: return null
            var noteId: Long? = null
            var dateCreated: String? = null
            var status: String? = null
            val comments = ArrayList<Comment>()
            for (child in e.children) {
                when (child.name) {
                    "id" -> noteId = child.stringValue().trim().toLongOrNull()
                    "date_created" -> dateCreated = child.stringValue().trim()
                    "status" -> status = child.stringValue().trim()
                    "comments" -> for (c in child.children) {
                        var date = ""
                        var user = ""
                        var action = ""
                        var text = ""
                        for (f in c.children) {
                            when (f.name) {
                                "date" -> date = f.stringValue().trim()
                                "user" -> user = f.stringValue().trim()
                                "action" -> action = f.stringValue().trim()
                                "text" -> text = f.stringValue().trim()
                            }
                        }
                        comments.add(Comment(date, action, text, user))
                    }
                }
            }
            return OsmNote(noteId ?: return null, status ?: return null, dateCreated ?: return null, comments, LatLon(lon = lon, lat = lat))
        }

        suspend fun download(id: Long): OsmNote {
            val url = OSM_SERVER.apiURL.appendingPathComponent("api/0.6/notes/$id")
            val doc = try {
                XmlDocument.parse(Http.data(url))
            } catch (e: app.kwi.util.UrlSessionError) {
                throw e
            } catch (_: Exception) {
                throw NoteError.parseError
            }
            return doc.rootElement().elements("note").firstOrNull()?.let { fromXml(it) } ?: throw NoteError.parseError
        }

        suspend fun download(box: OSMRect): List<OsmNote> {
            val bbox = "${box.origin.x},${box.origin.y},${box.origin.x + box.size.width},${box.origin.y + box.size.height}"
            val url = OSM_SERVER.apiURL.appendingPathComponent("api/0.6/notes").appendingQueryItems(linkedMapOf("closed" to "0", "bbox" to bbox))
            val doc = try {
                XmlDocument.parse(Http.data(url))
            } catch (_: Exception) {
                return emptyList()
            }
            return doc.rootElement().elements("note").mapNotNull { fromXml(it) }
        }
    }
}
