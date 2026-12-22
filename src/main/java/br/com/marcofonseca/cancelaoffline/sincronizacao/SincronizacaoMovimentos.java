package br.com.marcofonseca.cancelaoffline.sincronizacao;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "cancela.sincronizacao", name = "habilitada", havingValue = "true", matchIfMissing = true)
class SincronizacaoMovimentos {
    private static final Logger LOG = LoggerFactory.getLogger(SincronizacaoMovimentos.class);
    private static final int LIMITE_POR_EXECUCAO = 100;

    private final OutboxLocalRepository outbox;
    private final MovimentoCentralRepository central;
    private boolean interrompida;

    SincronizacaoMovimentos(OutboxLocalRepository outbox, MovimentoCentralRepository central) {
        this.outbox = outbox;
        this.central = central;
    }

    @Scheduled(fixedDelayString = "${cancela.sincronizacao.intervalo}")
    void enviarPendencias() {
        try {
            for (int enviados = 0; enviados < LIMITE_POR_EXECUCAO; enviados++) {
                var pendencia = outbox.buscarProximo();
                if (pendencia.isEmpty()) {
                    break;
                }
                MovimentoPendente movimento = pendencia.get();
                central.gravar(movimento);
                outbox.confirmarEnvio(movimento.eventoId());
            }
            if (interrompida) {
                LOG.info("Sincronização de movimentos retomada.");
                interrompida = false;
            }
        } catch (RuntimeException falha) {
            if (!interrompida) {
                LOG.warn("Envio interrompido. As pendências serão tentadas novamente.", falha);
                interrompida = true;
            }
        }
    }
}
