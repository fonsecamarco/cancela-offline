CREATE TABLE ticket (
    id UUID PRIMARY KEY,
    pista VARCHAR(64) NOT NULL CHECK (pista ~ '^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$'),
    entrada_em TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE outbox (
    id UUID PRIMARY KEY,
    ticket_id UUID NOT NULL REFERENCES ticket (id),
    tipo VARCHAR(32) NOT NULL,
    UNIQUE (ticket_id, tipo)
);
