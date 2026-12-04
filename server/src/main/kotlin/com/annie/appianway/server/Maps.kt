package com.annie.appianway.server

import com.annie.appianway.protocol.AdminMapEntry
import com.annie.appianway.protocol.Api
import com.annie.appianway.protocol.ApiErrors
import com.annie.appianway.protocol.MapEntry
import com.annie.appianway.protocol.MapRole
import com.annie.appianway.protocol.MapRules
import com.annie.appianway.protocol.MapShare
import com.annie.appianway.protocol.ProtocolJson
import com.annie.appianway.protocol.ShareSpec
import com.annie.appianway.protocol.UserInfo
import com.annie.appianway.protocol.UserRef
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.sql.Connection
import java.sql.ResultSet

internal class StoredMap(val entry: MapEntry, val document: String) {
    fun json(): String = "{\"entry\":" + ProtocolJson.encodeToString(MapEntry.serializer(), entry) + ",\"document\":" + document + "}"
}

// Changes made and accounts with maps affected
internal class Changed<T>(val result: T, val affected: Set<String>)

//Maps: info about maps stored on the server; map data, owner, shares, changes/versions
internal class Maps(
    private val db: Database,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxMapsPerAccount: Int = 1_000,
    private val maxBytesPerAccount: Long = 1024L * 1024 * 1024,
) {

    suspend fun listFor(user: UserInfo): List<MapEntry> = db.read { connection ->
        connection.query(
            """
            SELECT $ABOUT_A_MAP FROM maps m
            LEFT JOIN map_shares s ON s.map_id = m.id AND s.user_id = ?
            WHERE m.owner_id = ? OR s.user_id IS NOT NULL
            ORDER BY m.updated_at DESC, m.name
            """,
            user.id, user.id,
        ) { row -> connection.entry(row, user.id) }
    }

    suspend fun get(user: UserInfo, mapId: String): StoredMap = db.read { connection -> connection.load(mapId, user.id) ?: notFound(GONE) }

    suspend fun push(user: UserInfo, mapId: String, baseRevision: Long, document: JsonElement): Changed<MapEntry> {
        if (!Api.MAP_ID.matches(mapId)) invalid("That is not a map id format")
        if (baseRevision < 0) invalid("Rev cannot be negative.")
        val map = checked(document)
        if ((map["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content != mapId) invalid("The map says it is another one than the address does.")
        val name = (map["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty().trim().take(MAX_NAME_LENGTH).ifEmpty { "Untitled map" }
        val layers = (map["layers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val points = layers.sumOf { (it["points"] as? JsonArray)?.size ?: 0 }
        val text = map.toString()
        val bytes = text.toByteArray(Charsets.UTF_8).size.toLong()
        if (bytes > Api.MAX_MAP_BYTES) throw ApiException(HttpStatusCode.PayloadTooLarge, ApiErrors.TOO_LARGE, "The map is larger than this server allows")
        val now = clock()

        return db.write { connection ->
            val existing = connection.first("SELECT owner_id, revision, bytes FROM maps WHERE id = ?", mapId) { Triple(it.getString(1), it.getLong(2), it.getLong(3)) }
            if (existing == null) {
                if (baseRevision != 0L) notFound(GONE)
                connection.requireRoom(user.id, bytes, forNewMap = true, mapId = mapId, whose = "You have")
                connection.update(
                    """
                    INSERT INTO maps (id, owner_id, name, revision, document, bytes, layer_count, point_count, created_at, updated_at, updated_by)
                    VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    mapId, user.id, name, text, bytes, layers.size, points, now, now, user.id,
                )
            } else {
                val (ownerId, revision, storedBytes) = existing
                val role = connection.roleOf(mapId, ownerId, user.id)
                when {
                    role == null && baseRevision == 0L ->
                        throw ApiException(HttpStatusCode.Conflict, ApiErrors.ID_TAKEN, "Another map on this server has the same id.")
                    role == null -> forbidden("This map is not shared with you.")
                    !role.canEdit -> forbidden("This map is shared with you for viewing only.")
                    revision != baseRevision -> throw ApiException(
                        HttpStatusCode.Conflict, ApiErrors.CONFLICT, "The map has been changed on the server, conflict exists.",
                        current = connection.load(mapId, user.id)!!,
                    )
                }
                if (bytes > storedBytes) connection.requireRoom(ownerId, bytes, forNewMap = false, mapId = mapId, whose = "You have")
                connection.update(
                    "UPDATE maps SET name = ?, revision = revision + 1, document = ?, bytes = ?, layer_count = ?, point_count = ?, updated_at = ?, updated_by = ? WHERE id = ?",
                    name, text, bytes, layers.size, points, now, user.id, mapId,
                )
            }
            Changed(connection.about(mapId, user.id)!!, connection.everyoneOn(mapId))
        }
    }

    suspend fun share(user: UserInfo, mapId: String, shares: List<ShareSpec>): Changed<MapEntry> {
        if (shares.any { it.role != MapRole.Viewer }) invalid("A map is shared with someone to view.")
        if (shares.map { it.userId }.toSet().size != shares.size) invalid("The same account is on the list more than once.")
        return db.write { connection ->
            val ownerId = connection.first("SELECT owner_id FROM maps WHERE id = ?", mapId) { it.getString(1) } ?: notFound(GONE)
            if (ownerId != user.id) {
                if (connection.roleOf(mapId, ownerId, user.id) == null) notFound(GONE)
                forbidden("Only the owner of a map determines who it is shared with.")
            }
            if (shares.any { it.userId == ownerId }) invalid("A map owner has it already.")
            for (share in shares) {
                connection.first("SELECT 1 FROM users WHERE id = ? AND disabled = 0", share.userId) { true }
                    ?: invalid("One of the people on the list has no account on this server")
            }
            val affected = connection.everyoneOn(mapId).toMutableSet()
            connection.update("DELETE FROM map_shares WHERE map_id = ?", mapId)
            for (share in shares) {
                connection.update("INSERT INTO map_shares (map_id, user_id, role) VALUES (?, ?, ?)", mapId, share.userId, share.role.stored)
            }
            affected += connection.everyoneOn(mapId)
            Changed(connection.about(mapId, user.id)!!, affected)
        }
    }

    // server admin capabilities 
    suspend fun all(): List<AdminMapEntry> = db.read { connection ->
        connection.query(
            """
            SELECT m.id, m.name, m.revision, m.updated_at, m.layer_count, m.point_count, m.bytes,
                   u.id AS owner_id, u.username, u.display_name,
                   (SELECT COUNT(*) FROM map_shares s WHERE s.map_id = m.id) AS shared_with
            FROM maps m JOIN users u ON u.id = m.owner_id
            ORDER BY m.name COLLATE NOCASE, m.id
            """,
        ) { row ->
            AdminMapEntry(
                id = row.getString("id"),
                name = row.getString("name"),
                owner = UserRef(row.getString("owner_id"), row.getString("username"), row.getString("display_name")),
                revision = row.getLong("revision"),
                updatedAt = row.getLong("updated_at"),
                layerCount = row.getInt("layer_count"),
                pointCount = row.getInt("point_count"),
                bytes = row.getLong("bytes"),
                sharedWith = row.getInt("shared_with"),
            )
        }
    }

    //remove map from the server
    suspend fun remove(mapId: String): Changed<Unit> = db.write { connection ->
        val affected = connection.everyoneOn(mapId)
        if (connection.update("DELETE FROM maps WHERE id = ?", mapId) == 0) notFound(GONE)
        Changed(Unit, affected)
    }


    private fun Connection.requireRoom(ownerId: String, bytes: Long, forNewMap: Boolean, mapId: String, whose: String) {
        val (count, used) = first("SELECT COUNT(*), COALESCE(SUM(bytes), 0) FROM maps WHERE owner_id = ? AND id <> ?", ownerId, mapId) { it.getInt(1) to it.getLong(2) }
            ?: (0 to 0L)
        if (forNewMap && count >= maxMapsPerAccount) {
            throw ApiException(HttpStatusCode.Forbidden, ApiErrors.NO_ROOM, "$whose as many maps on this server as it keeps for one account ($maxMapsPerAccount).")
        }
        if (used + bytes > maxBytesPerAccount) {
            throw ApiException(HttpStatusCode.Forbidden, ApiErrors.NO_ROOM, "$whose no room left on this server: it keeps ${maxBytesPerAccount / (1024 * 1024)} MB of maps for one account.")
        }
    }

    private fun checked(document: JsonElement): JsonObject {
        val map = document as? JsonObject ?: invalid("A map is a JSON object.")
        if (deeperThan(map, MapRules.MAX_DEPTH)) invalid("That is nested more deeply than a map is.")
        if (!wellFormed(map)) invalid("The map has something in it thats not text, a number, true, false or null.")
        map.text("name", MapRules.MAX_NAME_LENGTH, "The map name", required = true)
        map.text("description", MapRules.MAX_DESCRIPTION_LENGTH, "The map description")
        map.text("baseMapId", ID_LENGTH, "The base map originally utilized")
        map.text("activeLayerId", ID_LENGTH, "The map “activeLayerId”", orNull = true)
        map.whole("createdAt", Long.MIN_VALUE..Long.MAX_VALUE, required = true)
        map.whole("updatedAt", Long.MIN_VALUE..Long.MAX_VALUE, required = true)
        map.whole("schemaVersion", 1L..MapRules.SCHEMA_VERSION)
        when (val camera = map["camera"]) {
            null, is JsonNull -> Unit
            is JsonObject -> for (field in listOf("lat", "lon", "zoom")) {
                val value = (camera[field] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
                if (value == null || !value.isFinite()) invalid("The map “camera” is not what it should be.")
            }
            else -> invalid("The map “camera” is not what it should be.")
        }

        map["key"]?.let { key ->
            val entries = key as? JsonArray ?: invalid("A map key is a list.")
            if (entries.size > MapRules.MAX_KEY_ENTRIES) invalid("A map key has at most ${MapRules.MAX_KEY_ENTRIES} lines.")
            val entryIds = HashSet<String>()
            for (item in entries) {
                val entry = item as? JsonObject ?: invalid("A line of the map key is a JSON object.")
                if (!entryIds.add(entry.id("A line of the key"))) invalid("Two lines of the map key have the same id.")
                entry.text("icon", ID_LENGTH, "A key line icon")
                entry.text("label", ID_LENGTH, "A key line label")
                entry.whole("color", 0L..MapRules.MAX_COLOR)
                entry.text("text", MapRules.MAX_NAME_LENGTH, "A key line text")
            }
        }

        val layers = map["layers"]?.let { it as? JsonArray ?: invalid("Map layers are a list.") } ?: return map
        if (layers.size > MapRules.MAX_LAYERS) invalid("A map has at most ${MapRules.MAX_LAYERS} layers.")
        val layerIds = HashSet<String>()
        val pointIds = HashSet<String>()
        val lineIds = HashSet<String>()
        for (entry in layers) {
            val layer = entry as? JsonObject ?: invalid("A layer is a JSON object.")
            if (!layerIds.add(layer.id("A layer"))) invalid("Two layers of the map have the same id.")
            layer.text("name", MapRules.MAX_NAME_LENGTH, "A layer name", required = true)
            layer["visible"]?.let { if (it !is JsonPrimitive || it.isString || it.booleanOrNull == null) invalid("A layer's “visible” is not what it should be.") }
            val points = layer["points"]?.let { it as? JsonArray ?: invalid("Layer points are a list.") }.orEmpty()
            for (item in points) {
                val point = item as? JsonObject ?: invalid("A point is a JSON object.")
                if (!pointIds.add(point.id("A point"))) invalid("Two points of the map have the same id.")
                point.text("name", MapRules.MAX_NAME_LENGTH, "A point name", required = true)
                point.text("description", MapRules.MAX_DESCRIPTION_LENGTH, "A point description")
                point.text("icon", ID_LENGTH, "A point icon")
                point.text("label", ID_LENGTH, "A point label")
                point.whole("color", 0L..MapRules.MAX_COLOR)
                point.coordinate("lat", MapRules.MAX_LATITUDE)
                point.coordinate("lon", MapRules.MAX_LONGITUDE)
            }
            val lines = layer["lines"]?.let { it as? JsonArray ?: invalid("Layer lines are a list.") }.orEmpty()
            for (item in lines) {
                val line = item as? JsonObject ?: invalid("A line is a JSON object.")
                if (!lineIds.add(line.id("A line"))) invalid("Two lines of the map have the same id.")
                line.text("name", MapRules.MAX_NAME_LENGTH, "A line name", required = true)
                line.text("description", MapRules.MAX_DESCRIPTION_LENGTH, "A line description")
                line.whole("color", 0L..MapRules.MAX_COLOR)
                line["closed"]?.let { if (it !is JsonPrimitive || it.isString || it.booleanOrNull == null) invalid("A line's “closed” is not what it should be.") }
                val along = line["points"] as? JsonArray ?: invalid("The points of a line are a list.")
                if (along.size < MapRules.MIN_LINE_POINTS) invalid("A line has at least ${MapRules.MIN_LINE_POINTS} points.")
                if (along.size > MapRules.MAX_LINE_POINTS) invalid("A line has at most ${MapRules.MAX_LINE_POINTS} points.")
                val alongIds = HashSet<String>()
                for (place in along) {
                    val point = place as? JsonObject ?: invalid("A point of a line is a JSON object.")
                    if (!alongIds.add(point.id("A point of a line"))) invalid("Two points of a line have the same id.")
                    point.text("name", MapRules.MAX_NAME_LENGTH, "The name of a point of a line")
                    point.coordinate("lat", MapRules.MAX_LATITUDE)
                    point.coordinate("lon", MapRules.MAX_LONGITUDE)
                }
            }
        }
        // version 1 had no lines
        if (lineIds.isNotEmpty() && ((map["schemaVersion"] as? JsonPrimitive)?.longOrNull ?: 1L) < MapRules.LINES_SCHEMA_VERSION) {
            invalid("The map has lines, but says it is of a make that has none.")
        }
        return map
    }

    private fun wellFormed(element: JsonElement): Boolean = when (element) {
        is JsonObject -> element.values.all(::wellFormed)
        is JsonArray -> element.all(::wellFormed)
        is JsonNull -> true
        is JsonPrimitive -> element.isString || element.content == "true" || element.content == "false" || NUMBER.matches(element.content)
    }

    private fun deeperThan(element: JsonElement, levels: Int): Boolean = when {
        levels < 0 -> true
        element is JsonObject -> element.values.any { deeperThan(it, levels - 1) }
        element is JsonArray -> element.any { deeperThan(it, levels - 1) }
        else -> false
    }

    private fun JsonObject.whole(field: String, range: LongRange, required: Boolean = false) {
        val value = this[field]
        if (value == null) {
            if (required) invalid("The map has no “$field”.")
            return
        }
        val number = (value as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        if (number == null || number !in range) invalid("The map's “$field” is not what it should be.")
    }

    private fun JsonObject.text(field: String, maxLength: Int, what: String, required: Boolean = false, orNull: Boolean = false) {
        val value = this[field]
        if (value == null || (orNull && value is JsonNull)) {
            if (required) invalid("$what is missing.")
            return
        }
        if (value !is JsonPrimitive || !value.isString) invalid("$what is not text.")
        if (value.content.length > maxLength) invalid("$what is longer than this server takes ($maxLength characters).")
    }

    private fun JsonObject.id(what: String): String {
        val id = (this["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid("$what of the map has no id.")
        if (!MapRules.ID.matches(id)) invalid("$what of the map has an id that is not one.")
        return id
    }

    private fun JsonObject.coordinate(field: String, most: Double) {
        val value = (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        if (value == null || !value.isFinite() || value < -most || value > most) invalid("A point of the map is not on the globe. Please put it on earth lol.")
    }

    private fun Connection.load(mapId: String, userId: String): StoredMap? =
        first(
            """
            SELECT $ABOUT_A_MAP, m.document FROM maps m
            LEFT JOIN map_shares s ON s.map_id = m.id AND s.user_id = ?
            WHERE m.id = ? AND (m.owner_id = ? OR s.user_id IS NOT NULL)
            """,
            userId, mapId, userId,
        ) { row -> StoredMap(entry(row, userId), row.getString("document")) }

    private fun Connection.about(mapId: String, userId: String): MapEntry? =
        first(
            """
            SELECT $ABOUT_A_MAP FROM maps m
            LEFT JOIN map_shares s ON s.map_id = m.id AND s.user_id = ?
            WHERE m.id = ? AND (m.owner_id = ? OR s.user_id IS NOT NULL)
            """,
            userId, mapId, userId,
        ) { row -> entry(row, userId) }

    private fun Connection.entry(row: ResultSet, userId: String): MapEntry {
        val mapId = row.getString("id")
        val ownerId = row.getString("owner_id")
        val isOwner = ownerId == userId
        return MapEntry(
            id = mapId,
            name = row.getString("name"),
            revision = row.getLong("revision"),
            updatedAt = row.getLong("updated_at"),
            updatedBy = row.getString("updated_by")?.let { userRef(it) },
            owner = userRef(ownerId) ?: UserRef(ownerId, "", ""),
            role = if (isOwner) MapRole.Owner else MapRole.Viewer,
            layerCount = row.getInt("layer_count"),
            pointCount = row.getInt("point_count"),
            shares = if (isOwner) sharesOf(mapId) else emptyList(),
        )
    }

    private fun Connection.sharesOf(mapId: String): List<MapShare> = query(
        """
        SELECT u.id, u.username, u.display_name FROM map_shares s JOIN users u ON u.id = s.user_id
        WHERE s.map_id = ? ORDER BY u.display_name COLLATE NOCASE, u.username
        """,
        mapId,
    ) { row -> MapShare(UserRef(row.getString(1), row.getString(2), row.getString(3)), MapRole.Viewer) }

    private fun Connection.userRef(userId: String): UserRef? =
        first("SELECT id, username, display_name FROM users WHERE id = ?", userId) { UserRef(it.getString(1), it.getString(2), it.getString(3)) }

    private fun Connection.roleOf(mapId: String, ownerId: String, userId: String): MapRole? =
        if (ownerId == userId) MapRole.Owner
        else first("SELECT 1 FROM map_shares WHERE map_id = ? AND user_id = ?", mapId, userId) { MapRole.Viewer }

    private fun Connection.everyoneOn(mapId: String): Set<String> =
        query("SELECT owner_id FROM maps WHERE id = ? UNION SELECT user_id FROM map_shares WHERE map_id = ?", mapId, mapId) { it.getString(1) }.toSet()

    private val MapRole.stored: String
        get() = when (this) {
            MapRole.Owner -> "owner"
            MapRole.Viewer -> "viewer"
        }

    private companion object {
        const val MAX_NAME_LENGTH = 200

        const val ABOUT_A_MAP = "m.id, m.owner_id, m.name, m.revision, m.updated_at, m.updated_by, m.layer_count, m.point_count"

        val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

        const val ID_LENGTH = 64
        const val GONE = "There is no such map on this server."
    }
}
