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
                RETURNING id, pista, entrada_em
                """)
                .param("id", id)
                .param("pista", pista)
                .query(this::mapearTicket)
                .single();
    }

    void registrarPendenciaDeEntrada(UUID eventoId, UUID ticketId) {
        jdbc.sql("""
                INSERT INTO outbox (id, ticket_id, tipo)
                VALUES (:eventoId, :ticketId, 'ENTRADA_REGISTRADA')
                """)
                .param("eventoId", eventoId)
                .param("ticketId", ticketId)
                .update();
    }

    Optional<Ticket> buscar(UUID id) {
        return jdbc.sql("SELECT id, pista, entrada_em FROM ticket WHERE id = :id")
                .param("id", id)
                .query(this::mapearTicket)
                .optional();
    }

    private Ticket mapearTicket(ResultSet linha, int numero) throws SQLException {
        return new Ticket(
                linha.getObject("id", UUID.class),
                linha.getString("pista"),
                linha.getObject("entrada_em", OffsetDateTime.class).toInstant());
    }
}
