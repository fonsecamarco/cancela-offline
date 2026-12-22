package br.com.marcofonseca.cancelaoffline.sincronizacao;

import java.time.OffsetDateTime;
import java.util.UUID;

record MovimentoPendente(UUID eventoId, UUID ticketId, String tipo, String pista, OffsetDateTime ocorridoEm) {
}
