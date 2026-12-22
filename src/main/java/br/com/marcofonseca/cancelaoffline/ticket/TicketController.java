package br.com.marcofonseca.cancelaoffline.ticket;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TicketController {
    private final TicketService servico;

    TicketController(TicketService servico) {
        this.servico = servico;
    }

    @PostMapping("/entradas")
    ResponseEntity<RespostaTicket> registrarEntrada(@Valid @RequestBody PedidoEntrada pedido) {
        Ticket ticket = servico.registrarEntrada(pedido.pista());
        return ResponseEntity.created(URI.create("/tickets/" + ticket.id()))
                .body(RespostaTicket.de(ticket));
    }

    @PostMapping("/tickets/{id}/saida")
    ResponseEntity<RespostaTicket> registrarSaida(@PathVariable UUID id) {
        try {
            return ResponseEntity.ok(RespostaTicket.de(servico.registrarSaida(id)));
        } catch (TicketService.TicketNaoEncontrado excecao) {
            return ResponseEntity.notFound().build();
        } catch (TicketService.SaidaJaRegistrada excecao) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
    }

    @GetMapping("/tickets/{id}")
    ResponseEntity<RespostaTicket> buscar(@PathVariable UUID id) {
        return ResponseEntity.of(servico.buscar(id).map(RespostaTicket::de));
    }

    record PedidoEntrada(@NotNull @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{0,63}") String pista) {
    }

    record RespostaTicket(
            UUID id,
            String pista,
            Instant entradaEm,
            @JsonInclude(JsonInclude.Include.NON_NULL) Instant saidaEm) {
        static RespostaTicket de(Ticket ticket) {
            return new RespostaTicket(ticket.id(), ticket.pista(), ticket.entradaEm(), ticket.saidaEm());
        }
    }
}
