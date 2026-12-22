package br.com.marcofonseca.cancelaoffline.sincronizacao;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ConfiguracaoLocalRepository {
    private final JdbcClient jdbc;

    ConfiguracaoLocalRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void aplicar(ConfiguracaoPista configuracao) {
        jdbc.sql("""
                INSERT INTO configuracao_pista (pista, nome_exibicao, versao)
                VALUES (:pista, :nomeExibicao, :versao)
                ON CONFLICT (pista) DO UPDATE
                SET nome_exibicao = EXCLUDED.nome_exibicao, versao = EXCLUDED.versao
                WHERE configuracao_pista.versao < EXCLUDED.versao
                """)
                .param("pista", configuracao.pista())
                .param("nomeExibicao", configuracao.nomeExibicao())
                .param("versao", configuracao.versao())
                .update();
    }
}
