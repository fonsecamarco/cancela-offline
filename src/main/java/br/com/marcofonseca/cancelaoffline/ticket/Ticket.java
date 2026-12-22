package br.com.marcofonseca.cancelaoffline.ticket;

import java.time.Instant;
import java.util.UUID;

record Ticket(UUID id, String pista, Instant entradaEm, Instant saidaEm) {
}
