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
    CHECK ((ended_at IS NULL) = (snapshot IS NOT NULL))
);
CREATE UNIQUE INDEX one_active_party ON parties ((1)) WHERE ended_at IS NULL;
CREATE TABLE receipts (
    party_id TEXT NOT NULL REFERENCES parties(id),
    actor_id TEXT NOT NULL,
    command_id TEXT NOT NULL,
    fingerprint TEXT NOT NULL,
    response TEXT NOT NULL,
    PRIMARY KEY (party_id,actor_id,command_id)
);
CREATE TABLE results (
    party_id TEXT NOT NULL REFERENCES parties(id),
    item_id TEXT PRIMARY KEY,
    entry TEXT NOT NULL
);
CREATE INDEX party_results ON results(party_id);
