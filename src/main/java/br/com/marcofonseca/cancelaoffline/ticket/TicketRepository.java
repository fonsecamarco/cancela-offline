package br.com.marcofonseca.cancelaoffline.ticket;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class TicketRepository {
    private final JdbcClient jdbc;

    TicketRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Ticket inserir(UUID id, String pista) {
        return jdbc.sql("""
                INSERT INTO ticket (id, pista) VALUES (:id, :pista)
                RETURNING id, pista, entrada_em, saida_em
                """)
                .param("id", id)
                .param("pista", pista)
                .query(this::mapearTicket)
                .single();
    }

    Optional<Ticket> registrarSaida(UUID id) {
        return jdbc.sql("""
                UPDATE ticket SET saida_em = CURRENT_TIMESTAMP
                WHERE id = :id AND saida_em IS NULL
                RETURNING id, pista, entrada_em, saida_em
                """)
                .param("id", id)
                .query(this::mapearTicket)
                .optional();
    }

    void registrarPendencia(UUID eventoId, UUID ticketId, String tipo) {
        jdbc.sql("""
                INSERT INTO outbox (id, ticket_id, tipo)
                VALUES (:eventoId, :ticketId, :tipo)
                """)
                .param("eventoId", eventoId)
                .param("ticketId", ticketId)
                .param("tipo", tipo)
                .update();
    }

    Optional<Ticket> buscar(UUID id) {
        return jdbc.sql("SELECT id, pista, entrada_em, saida_em FROM ticket WHERE id = :id")
                .param("id", id)
                .query(this::mapearTicket)
                .optional();
    }

    private Ticket mapearTicket(ResultSet linha, int numero) throws SQLException {
        OffsetDateTime saidaEm = linha.getObject("saida_em", OffsetDateTime.class);
        return new Ticket(
                linha.getObject("id", UUID.class),
                linha.getString("pista"),
                linha.getObject("entrada_em", OffsetDateTime.class).toInstant(),
                saidaEm == null ? null : saidaEm.toInstant());
    }
}
