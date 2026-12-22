package br.com.marcofonseca.cancelaoffline.ticket;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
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
        repositorio.registrarPendencia(UUID.randomUUID(), ticket.id(), "ENTRADA_REGISTRADA");
        return ticket;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Ticket registrarSaida(UUID id) {
        Ticket ticket = repositorio.registrarSaida(id).orElseThrow(() -> {
            if (repositorio.buscar(id).isEmpty()) {
                return new TicketNaoEncontrado();
            }
            return new SaidaJaRegistrada();
        });
        repositorio.registrarPendencia(UUID.randomUUID(), id, "SAIDA_REGISTRADA");
        return ticket;
    }

    Optional<Ticket> buscar(UUID id) {
        return repositorio.buscar(id);
    }

    static class TicketNaoEncontrado extends RuntimeException {
    }

    static class SaidaJaRegistrada extends RuntimeException {
    }
}
