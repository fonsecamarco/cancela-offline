package br.com.marcofonseca.cancelaoffline.sincronizacao;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "cancela.sincronizacao", name = "habilitada", havingValue = "true", matchIfMissing = true)
class SincronizacaoConfiguracoes {
    private static final Logger LOG = LoggerFactory.getLogger(SincronizacaoConfiguracoes.class);
    private static final int LIMITE_POR_EXECUCAO = 100;

    private final ConfiguracaoCentralRepository central;
    private final ConfiguracaoLocalRepository local;
    private boolean interrompida;

    SincronizacaoConfiguracoes(ConfiguracaoCentralRepository central, ConfiguracaoLocalRepository local) {
        this.central = central;
        this.local = local;
    }

    @Scheduled(fixedDelayString = "${cancela.sincronizacao.intervalo}")
    void receberPendencias() {
        try {
            for (int recebidas = 0; recebidas < LIMITE_POR_EXECUCAO; recebidas++) {
                var pendencia = central.buscarProxima();
                if (pendencia.isEmpty()) {
                    break;
                }
                ConfiguracaoPista configuracao = pendencia.get();
                local.aplicar(configuracao);
                central.confirmarEntrega(configuracao.versao());
            }
            if (interrompida) {
                LOG.info("Sincronização de configurações retomada.");
                interrompida = false;
            }
        } catch (RuntimeException falha) {
            if (!interrompida) {
                LOG.warn("Recebimento de configurações interrompido. As pendências serão tentadas novamente.", falha);
                interrompida = true;
            }
        }
    }
}
