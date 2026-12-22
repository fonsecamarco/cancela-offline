CREATE TABLE configuracao_pista (
    versao BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    pista VARCHAR(64) NOT NULL CHECK (pista ~ '^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$'),
    nome_exibicao VARCHAR(120) NOT NULL CHECK (nome_exibicao ~ '[^[:space:]]'),
    entregue_em TIMESTAMPTZ
);

CREATE INDEX configuracao_pista_pendente_idx
    ON configuracao_pista (versao) WHERE entregue_em IS NULL;
