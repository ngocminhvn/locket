#!/usr/bin/env python3
"""Exercise the production 4→5 SQL with the v4 Room schema and synthetic rows."""
import re
import sqlite3
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main/java/com/locket/app"
V4 = """
CREATE TABLE IF NOT EXISTS `moments` (`id` TEXT NOT NULL, `userUid` TEXT NOT NULL, `userName` TEXT NOT NULL, `userAvatarUrl` TEXT NOT NULL, `thumbnailUrl` TEXT NOT NULL, `videoUrl` TEXT, `caption` TEXT NOT NULL, `timestampSeconds` INTEGER NOT NULL, `timeAgo` TEXT NOT NULL, `md5` TEXT NOT NULL, `isLocal` INTEGER NOT NULL, `reactionsJson` TEXT NOT NULL, `overlaysJson` TEXT NOT NULL DEFAULT '[]', PRIMARY KEY(`id`));
CREATE TABLE IF NOT EXISTS `friends` (`uid` TEXT NOT NULL, `username` TEXT NOT NULL, `displayName` TEXT NOT NULL, `avatarUrl` TEXT NOT NULL, `isBestFriend` INTEGER NOT NULL, PRIMARY KEY(`uid`));
CREATE TABLE IF NOT EXISTS `conversations` (`id` TEXT NOT NULL, `friendUid` TEXT NOT NULL, `friendUsername` TEXT NOT NULL, `friendDisplayName` TEXT NOT NULL, `friendAvatarUrl` TEXT NOT NULL, `lastMessage` TEXT NOT NULL, `timeAgo` TEXT NOT NULL, `unreadCount` INTEGER NOT NULL, `lastMessageAtMs` INTEGER, PRIMARY KEY(`id`));
CREATE TABLE IF NOT EXISTS `chat_messages` (`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `senderUid` TEXT NOT NULL, `isMe` INTEGER NOT NULL, `text` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL, `clientToken` TEXT, `replyMomentUid` TEXT, `thumbnailUrl` TEXT, `reactionsJson` TEXT NOT NULL, PRIMARY KEY(`id`));
CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT);
INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '2a7460629c1a94f092e7da398c3c86c0');
PRAGMA user_version = 4;
"""


def migration(connection):
    source = (APP / "LocketApplication.kt").read_text()
    version4 = source.split("Migration(4, 5)", 1)[1].split("Migration(5, 6)", 1)[0]
    statements = re.findall(r'db.execSQL\("([^"]+)"\)', version4)
    assert len(statements) == 3
    with connection:
        for statement in statements:
            connection.execute(statement)


def assert_index(connection, sql, arguments, name):
    rows = connection.execute("EXPLAIN QUERY PLAN " + sql, arguments)
    plan = " ".join(row[3] for row in rows)
    assert name in plan and "TEMP B-TREE" not in plan, plan


def main():
    connection = sqlite3.connect(":memory:")
    connection.executescript(V4)
    with connection:
        connection.executemany(
            "INSERT INTO moments VALUES (?,?,?,'','thumb',NULL,'caption',?,'','',0,'{}','[]')",
            [(f"{i:04d}", f"owner-{i % 2}", "name", i // 5) for i in range(503)],
        )
        connection.executemany(
            "INSERT INTO chat_messages VALUES (?,?,'sender',1,'text',?,'token','reply','thumb','[]')",
            [(f"{i:04d}", f"conversation-{i % 2}", i // 5) for i in range(503)],
        )
        connection.execute("INSERT INTO friends VALUES ('friend','username','name','avatar',1)")
        connection.execute("INSERT INTO conversations VALUES ('conversation','friend','','','','','',0,NULL)")

    tables = ("moments", "chat_messages", "friends", "conversations")
    before = {table: connection.execute(f"SELECT * FROM {table}").fetchall() for table in tables}
    migration(connection)
    source = (APP / "LocketApplication.kt").read_text()
    version5 = source.split("Migration(5, 6)", 1)[1].split(".fallbackToDestructiveMigration", 1)[0]
    statements = re.findall(r'db.execSQL\("([^"]+)"\)', version5)
    assert len(statements) == 1
    with connection:
        connection.execute(statements[0])
        connection.execute("INSERT INTO rewind_picks VALUES ('owner-0','2026-11','sample','friend','thumb',NULL,'',1,'[]')")
    assert connection.execute("SELECT count(*) FROM rewind_picks").fetchone() == (1,)
    for table in tables:
        assert len(before[table]) > 0
        assert set(connection.execute(f"SELECT * FROM {table}")) == set(before[table])

    newest = "SELECT id,timestampSeconds FROM moments ORDER BY timestampSeconds DESC,id DESC LIMIT ?"
    older = """SELECT id,timestampSeconds FROM moments WHERE (timestampSeconds,id)<(?,?)
               ORDER BY timestampSeconds DESC,id DESC LIMIT ?"""
    assert_index(connection, newest, (100,), "index_moments_timestampSeconds_id")
    assert_index(connection, older, (50, "0250", 100), "index_moments_timestampSeconds_id")
    own = """SELECT id FROM moments WHERE userUid=? AND (timestampSeconds,id)<(?,?)
             ORDER BY timestampSeconds DESC,id DESC LIMIT ?"""
    assert_index(connection, own, ("owner-0", 50, "0250", 100), "index_moments_userUid_timestampSeconds_id")
    dao_source = (APP / "storage/db/LocketDatabase.kt").read_text()
    for name, boundaries in (
        ("newestChatMessageKeys", (None,)),
        ("olderChatMessageKeys", ((50, "0250"), (1, "0007"), (0, "0000"))),
    ):
        match = re.search(r'@Query\("""\s*([^"]+)"""\)\s*suspend fun ' + name + r'\(', dao_source)
        assert match is not None, name
        sql = match.group(1).strip()
        for boundary in boundaries:
            for conversation in ("conversation-0", "conversation-1", "missing"):
                arguments = {"conversationId": conversation, "limit": 101}
                if boundary is not None:
                    arguments.update(time=boundary[0], id=boundary[1])
                assert_index(connection, sql, arguments,
                             "COVERING INDEX index_chat_messages_conversationId_createdAtMs_id")
                expected = sorted(
                    ((row[5], row[0]) for row in before["chat_messages"]
                     if row[1] == conversation and (boundary is None or (row[5], row[0]) < boundary)),
                    reverse=True,
                )[:101]
                assert connection.execute(sql, arguments).fetchall() == expected
    page = list(connection.execute(newest, (100,)))
    ids = []
    while page:
        ids.extend(row[0] for row in page)
        tail, timestamp = page[-1]
        page = list(connection.execute(older, (timestamp, tail, 100)))
    assert ids == [f"{i:04d}" for i in range(502, -1, -1)]
    assert connection.execute("PRAGMA integrity_check").fetchone() == ("ok",)
    print("Room v4 SQL fixture preserved four tables, indexed queries and all 503 tied-timestamp rows.")


if __name__ == "__main__":
    main()
