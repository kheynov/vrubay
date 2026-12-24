CREATE TABLE sessions (
    id TEXT PRIMARY KEY,
    token_hash TEXT NOT NULL UNIQUE,
    role TEXT NOT NULL CHECK(role IN ('GUEST', 'OWNER')),
    name TEXT NOT NULL,
    emoji TEXT NOT NULL,
    expires_at INTEGER NOT NULL
);
CREATE TABLE pairings (
    token_hash TEXT PRIMARY KEY,
    expires_at INTEGER NOT NULL
);
CREATE TABLE parties (
    id TEXT PRIMARY KEY,
    started_at INTEGER NOT NULL,
    last_seen INTEGER NOT NULL,
    ended_at INTEGER,
    reason TEXT,
    snapshot TEXT,
    position_ms INTEGER,
    CHECK ((ended_at IS NULL) = (snapshot IS NOT NULL))
);
CREATE UNIQUE INDEX one_active_party ON parties ((1)) WHERE ended_at IS NULL;
CREATE TABLE receipts (
    party_id TEXT NOT NULL REFERENCES parties(id),
    actor_id TEXT NOT NULL,
    command_id TEXT NOT NULL,
    fingerprint TEXT NOT NULL,
    revision INTEGER NOT NULL,
    item_id TEXT,
    PRIMARY KEY (party_id,actor_id,command_id)
);
CREATE TABLE results (
    party_id TEXT NOT NULL REFERENCES parties(id),
    item_id TEXT PRIMARY KEY,
    media TEXT NOT NULL,
    live INTEGER NOT NULL,
    title TEXT,
    author_id TEXT NOT NULL,
    name TEXT NOT NULL,
    emoji TEXT NOT NULL,
    added INTEGER NOT NULL,
    outcome TEXT NOT NULL,
    played_at INTEGER NOT NULL
);
CREATE INDEX party_results ON results(party_id);
CREATE TABLE tv_device (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    credential TEXT NOT NULL
);
