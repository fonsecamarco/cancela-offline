package br.com.marcofonseca.cancelaoffline.sincronizacao;

import java.util.Optional;

import org.springframework.stereotype.Repository;

@Repository
class ConfiguracaoCentralRepository {
    private final BancoCentral central;

    ConfiguracaoCentralRepository(BancoCentral central) {
        this.central = central;
    }

    Optional<ConfiguracaoPista> buscarProxima() {
        return central.jdbc().sql("""
                SELECT versao, pista, nome_exibicao
                FROM configuracao_pista
                WHERE entregue_em IS NULL
                ORDER BY versao
                LIMIT 1
                """)
                .query((linha, numero) -> new ConfiguracaoPista(
                        linha.getLong("versao"),
                        linha.getString("pista"),
                        linha.getString("nome_exibicao")))
                .optional();
    }

    void confirmarEntrega(long versao) {
        central.executarEmTransacao(jdbc -> jdbc.sql("""
                UPDATE configuracao_pista SET entregue_em = CURRENT_TIMESTAMP
                WHERE versao = :versao AND entregue_em IS NULL
                """)
                .param("versao", versao)
                .update());
    }
}
