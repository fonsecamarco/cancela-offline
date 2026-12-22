package br.com.marcofonseca.cancelaoffline.sincronizacao;

import java.util.Properties;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
class MovimentoCentralRepository {
    private final JdbcClient jdbc;
    private final TransactionTemplate transacao;
    private final Flyway flyway;
    private boolean esquemaMigrado;

    MovimentoCentralRepository(
            @Value("${cancela.central.url}") String url,
            @Value("${cancela.central.usuario}") String usuario,
            @Value("${cancela.central.senha}") String senha) {
        var conexao = new DriverManagerDataSource(url, usuario, senha);
        var limites = new Properties();
        limites.setProperty("connectTimeout", "2");
        limites.setProperty("loginTimeout", "3");
        limites.setProperty("socketTimeout", "5");
        conexao.setConnectionProperties(limites);

        jdbc = JdbcClient.create(conexao);
        transacao = new TransactionTemplate(new JdbcTransactionManager(conexao));
        flyway = Flyway.configure()
                .dataSource(conexao)
                .locations("classpath:db/central")
                .load();
    }

    void gravar(MovimentoPendente movimento) {
        if (!esquemaMigrado) {
            flyway.migrate();
            esquemaMigrado = true;
        }

        try {
            transacao.executeWithoutResult(status -> jdbc.sql("""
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
        } catch (DataAccessException | TransactionException falha) {
            esquemaMigrado = false;
            throw falha;
        }
    }
}
