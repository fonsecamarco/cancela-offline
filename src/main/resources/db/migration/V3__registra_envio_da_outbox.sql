ALTER TABLE outbox ADD COLUMN enviado_em TIMESTAMPTZ;

CREATE INDEX outbox_pendencias_idx ON outbox (ticket_id) WHERE enviado_em IS NULL;
