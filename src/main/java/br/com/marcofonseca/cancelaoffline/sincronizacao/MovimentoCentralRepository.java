package br.com.marcofonseca.cancelaoffline.sincronizacao;

import org.springframework.stereotype.Repository;

@Repository
class MovimentoCentralRepository {
    private final BancoCentral central;

    MovimentoCentralRepository(BancoCentral central) {
        this.central = central;
    }

    void gravar(MovimentoPendente movimento) {
        central.executarEmTransacao(jdbc -> jdbc.sql("""
                INSERT INTO movimento (evento_id, ticket_id, tipo, pista, ocorrido_em)
                VALUES (:eventoId, :ticketId, :tipo, :pista, :ocorridoEm)
                ON CONFLICT (evento_id) DO NOTHING
                """)
                .param("eventoId", movimento.eventoId())
                .param("ticketId", movimento.ticketId())
                .param("tipo", movimento.tipo())
                .param("pista", movimento.pista())
                .param("ocorridoEm", movimento.ocorridoEm())
                .update());
    }
}
