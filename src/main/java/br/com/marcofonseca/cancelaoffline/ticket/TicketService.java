package br.com.marcofonseca.cancelaoffline.ticket;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class TicketService {
    private final TicketRepository repositorio;

    TicketService(TicketRepository repositorio) {
        this.repositorio = repositorio;
    }

    @Transactional
    public Ticket registrarEntrada(String pista) {
        Ticket ticket = repositorio.inserir(UUID.randomUUID(), pista);
        repositorio.registrarPendenciaDeEntrada(UUID.randomUUID(), ticket.id());
        return ticket;
    }

    Optional<Ticket> buscar(UUID id) {
        return repositorio.buscar(id);
    }
}
