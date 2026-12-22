package br.com.marcofonseca.cancelaoffline.sincronizacao;

import java.util.Properties;
import java.util.function.Consumer;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class BancoCentral {
    private final JdbcClient jdbc;
    private final TransactionTemplate transacao;
    private final Flyway flyway;
    private boolean esquemaMigrado;

    BancoCentral(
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

    synchronized JdbcClient jdbc() {
        if (!esquemaMigrado) {
            flyway.migrate();
            esquemaMigrado = true;
        }
        return jdbc;
    }

    void executarEmTransacao(Consumer<JdbcClient> operacao) {
        var cliente = jdbc();
        transacao.executeWithoutResult(status -> operacao.accept(cliente));
    }
}
