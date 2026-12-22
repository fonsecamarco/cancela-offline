package br.com.marcofonseca.cancelaoffline.sincronizacao;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class OutboxLocalRepository {
    private final JdbcClient jdbc;

    OutboxLocalRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<MovimentoPendente> buscarProximo() {
        return jdbc.sql("""
                SELECT o.id, o.ticket_id, o.tipo, t.pista,
                       CASE o.tipo WHEN 'ENTRADA_REGISTRADA' THEN t.entrada_em ELSE t.saida_em END AS ocorrido_em
                FROM outbox o
                JOIN ticket t ON t.id = o.ticket_id
                WHERE o.enviado_em IS NULL
                  AND (
                      o.tipo = 'ENTRADA_REGISTRADA'
                      OR (o.tipo = 'SAIDA_REGISTRADA' AND EXISTS (
                          SELECT 1 FROM outbox entrada
                          WHERE entrada.ticket_id = o.ticket_id
                            AND entrada.tipo = 'ENTRADA_REGISTRADA'
                            AND entrada.enviado_em IS NOT NULL
                      ))
                  )
                ORDER BY t.entrada_em, o.ticket_id
                LIMIT 1
                """)
                .query((linha, numero) -> new MovimentoPendente(
                        linha.getObject("id", UUID.class),
                        linha.getObject("ticket_id", UUID.class),
                        linha.getString("tipo"),
                        linha.getString("pista"),
                        linha.getObject("ocorrido_em", OffsetDateTime.class)))
                .optional();
    }

    void confirmarEnvio(UUID eventoId) {
        jdbc.sql("""
                UPDATE outbox SET enviado_em = CURRENT_TIMESTAMP
                WHERE id = :id AND enviado_em IS NULL
                """)
                .param("id", eventoId)
                .update();
    }
}
