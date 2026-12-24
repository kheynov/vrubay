package ru.kheynov.vrubay.server.data

import ru.kheynov.vrubay.protocol.*
import ru.kheynov.vrubay.server.application.*
import ru.kheynov.vrubay.core.*
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

private const val SCHEMA_VERSION = 201

internal class Database(path: Path) : Storage, AutoCloseable {
    private val db: Connection

    init {
        Files.createDirectories(path.toAbsolutePath().parent)
        db = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath())
        try {
            val version = rows("PRAGMA user_version") { it.getInt(1) }.single()
            check(version == 0 || version == SCHEMA_VERSION) {
                "Database version $version is incompatible. Start with an empty data-v2 directory (see docs/server.md)."
            }
            db.createStatement().use {
                it.execute("PRAGMA busy_timeout = 5000")
                it.execute("PRAGMA foreign_keys = ON")
                it.execute("PRAGMA journal_mode = WAL")
            }
            if (version == 0) transaction {
                val schema = checkNotNull(javaClass.getResourceAsStream("/migrations/001.sql"))
                schema.bufferedReader().use { reader ->
                    reader.readText().split(';').filter(String::isNotBlank).forEach { sql ->
                        db.createStatement().use { it.execute(sql) }
                    }
                }
                update("PRAGMA user_version = $SCHEMA_VERSION")
            }
        } catch (failure: Throwable) {
            db.close()
            throw failure
        }
    }

    @Synchronized
    override fun <T> transaction(action: () -> T): T {
        db.autoCommit = false
        try {
            val result = action()
            db.commit()
            return result
        } catch (failure: Throwable) {
            db.rollback()
            throw failure
        } finally {
            db.autoCommit = true
        }
    }

    @Synchronized private fun update(sql: String, vararg args: Any?): Int = db.prepareStatement(sql).use { stmt ->
        args.forEachIndexed { index, arg -> stmt.setObject(index + 1, arg) }
        stmt.executeUpdate()
    }

    @Synchronized private fun <T> rows(sql: String, vararg args: Any?, read: (ResultSet) -> T): List<T> =
        db.prepareStatement(sql).use { stmt ->
            args.forEachIndexed { index, arg -> stmt.setObject(index + 1, arg) }
            stmt.executeQuery().use { rs -> buildList { while (rs.next()) add(read(rs)) } }
        }

    override fun session(token: String, now: Long): Identity? =
        rows("SELECT id, name, emoji FROM sessions WHERE token_hash=? AND expires_at>?", digest(token), now) {
            Identity(Role.GUEST, Profile(it.getString(1), it.getString(2), it.getString(3)))
        }.singleOrNull()

    override fun createSession(user: Identity, now: Long): Session {
        val token = secret()
        update("DELETE FROM sessions WHERE expires_at<=? OR id=?", now, user.profile.id)
        update(
            "INSERT INTO sessions(id,token_hash,name,emoji,expires_at) VALUES(?,?,?,?,?)",
            user.profile.id, digest(token), user.profile.name, user.profile.emoji,
            now + SESSION_SECONDS * 1000L,
        )
        return Session(token, user)
    }

    override fun rename(profile: Profile) {
        if (update("UPDATE sessions SET name=?, emoji=? WHERE id=?", profile.name, profile.emoji, profile.id) != 1) {
            reject("unauthorized", 401)
        }
    }

    override fun revoke(user: Identity) {
        update("DELETE FROM sessions WHERE id=?", user.profile.id)
    }

    override fun pairedTv(): String? = rows("SELECT credential FROM tv_device WHERE id=1") {
        it.getString(1)
    }.singleOrNull()

    override fun replaceTv(credential: String) {
        update("INSERT OR REPLACE INTO tv_device(id, credential) VALUES (1, ?)", credential)
    }

    override fun load(): Saved? = rows(
        "SELECT id,started_at,snapshot,last_seen,position_ms FROM parties",
    ) {
        val progress = it.getLong(5).takeUnless { _ -> it.wasNull() }
        Saved(restoreParty(it.getString(1), it.getLong(2), it.getString(3), progress), it.getLong(4))
    }.singleOrNull()

    // Position ticks must not rewrite the entire queue. A structural write folds in the last tick.
    override fun progress(partyId: String, position: Long, now: Long) {
        update("UPDATE parties SET position_ms=?,last_seen=? WHERE id=?", position, now, partyId)
    }

    // The ordered active queue and the playback attempt are committed as one document.
    override fun save(party: PartyState, now: Long) {
        update(
            """INSERT INTO parties(id,started_at,snapshot,last_seen) VALUES(?,?,?,?)
               ON CONFLICT(id) DO UPDATE SET started_at=excluded.started_at, snapshot=excluded.snapshot,
                 last_seen=excluded.last_seen, position_ms=NULL""",
            party.id.value, party.startedAt.toEpochMilli(), party.document(), now,
        )
    }

    override fun heartbeat(partyId: String, now: Long) {
        update("UPDATE parties SET last_seen=? WHERE id=?", now, partyId)
    }

    override fun clearHistory() {
        update("DELETE FROM results")
    }

    override fun result(partyId: String, item: Order, outcome: ResultKind, now: Long) {
        val row = StoredOrder(item)
        update(
            """INSERT INTO results(party_id,item_id,media,live,title,author_id,name,emoji,added,outcome,played_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?)""",
            partyId, row.id, row.media, row.live, row.title, row.author, row.name, row.emoji, row.added, outcome.name, now,
        )
    }

    override fun results(partyId: String): List<ResultEntry> = rows(
        "SELECT item_id,media,live,title,author_id,name,emoji,added,outcome,played_at FROM results WHERE party_id=? ORDER BY rowid",
        partyId,
    ) {
        val order = StoredOrder(it.getString(1), it.getString(2), it.getBoolean(3), it.getString(4),
            it.getString(5), it.getString(6), it.getString(7), it.getLong(8))
        ResultEntry(order.restore().dto(), Outcome.valueOf(it.getString(9)), it.getLong(10))
    }

    override fun receipt(partyId: String, userId: String, key: CommandId, signature: String): Ack? = rows(
        "SELECT fingerprint,revision,item_id FROM receipts WHERE party_id=? AND actor_id=? AND command_id=?",
        partyId, userId, key.value,
    ) {
        if (it.getString(1) != signature) reject("command_id_reused", 409)
        Ack(partyId, it.getLong(2), it.getString(3))
    }.singleOrNull()

    override fun remember(actorId: String, key: CommandId, signature: String, response: Ack) {
        update(
            "INSERT INTO receipts(party_id,actor_id,command_id,fingerprint,revision,item_id) VALUES(?,?,?,?,?,?)",
            response.partyId, actorId, key.value, signature, response.revision, response.itemId,
        )
    }

    @Synchronized override fun close() = db.close()
}
