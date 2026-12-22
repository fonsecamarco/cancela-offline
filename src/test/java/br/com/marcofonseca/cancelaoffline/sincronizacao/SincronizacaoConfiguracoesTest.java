package br.com.marcofonseca.cancelaoffline.sincronizacao;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import br.com.marcofonseca.cancelaoffline.CancelaOfflineAplicacao;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Testcontainers
class SincronizacaoConfiguracoesTest {
    @Container
    static final PostgreSQLContainer LOCAL = new PostgreSQLContainer("postgres:17");

    @Container
    static final PostgreSQLContainer CENTRAL = new PostgreSQLContainer("postgres:17");

    @Test
    void recebeAtualizacaoAposReconectarEConfirmaReenviosSemAlterarACopia() throws Exception {
        var conexaoCentral = conexao(CENTRAL);
        var central = JdbcClient.create(conexaoCentral);
        var local = JdbcClient.create(conexao(LOCAL));
        Flyway.configure().dataSource(conexaoCentral).locations("classpath:db/central").target("1").load().migrate();
        central.sql("""
                INSERT INTO movimento (evento_id, ticket_id, tipo, pista, ocorrido_em)
                VALUES ('276de64c-b4a0-4f11-b176-7ae0ae73aa41', '02cabf08-293f-486e-a54d-a9fd901fb584',
                        'ENTRADA_REGISTRADA', 'entrada-legada', CURRENT_TIMESTAMP)
                """).update();

        // O publicador mantém acesso enquanto a aplicação perde a conexão.
        central.sql("CREATE ROLE sincronizador LOGIN SUPERUSER PASSWORD 'teste-local'").update();
        try (var aplicacao = SpringApplication.run(CancelaOfflineAplicacao.class,
                "--server.port=0",
                "--spring.datasource.url=" + LOCAL.getJdbcUrl(),
                "--spring.datasource.username=" + LOCAL.getUsername(),
                "--spring.datasource.password=" + LOCAL.getPassword(),
                "--cancela.central.url=" + CENTRAL.getJdbcUrl(),
                "--cancela.central.usuario=sincronizador",
                "--cancela.central.senha=teste-local",
                "--cancela.sincronizacao.intervalo=200ms");
                HttpClient http = HttpClient.newHttpClient()) {
            int porta = ((WebServerApplicationContext) aplicacao).getWebServer().getPort();
            var json = aplicacao.getBean(JsonMapper.class);
            await().atMost(Duration.ofSeconds(20)).until(() -> central.sql("""
                    SELECT to_regclass('public.configuracao_pista') IS NOT NULL
                    """).query(Boolean.class).single());
            assertThat(central.sql("SELECT count(*) FROM movimento WHERE pista = 'entrada-legada'")
                    .query(Long.class).single()).isEqualTo(1);

            long inicial = publicar(central, "Acesso principal");
            aguardarConfirmacao(central, inicial);
            assertThat(copia(local)).isEqualTo(new ConfiguracaoPista(inicial, "entrada-1", "Acesso principal"));
            assertThat(local.sql("SELECT count(*) FROM outbox").query(Long.class).single()).isZero();

            central.sql("ALTER ROLE sincronizador NOLOGIN").update();
            var conexaoBloqueada = new DriverManagerDataSource(CENTRAL.getJdbcUrl(), "sincronizador", "teste-local");
            assertThatThrownBy(() -> JdbcClient.create(conexaoBloqueada).sql("SELECT 1").query(Integer.class).single())
                    .isInstanceOf(CannotGetJdbcConnectionException.class);
            long revisada = publicar(central, "Acesso visitantes");
            impedirConfirmacao(central);
            UUID ticketOffline = emitirTicket(http, porta, json);
            assertThat(copia(local)).isEqualTo(new ConfiguracaoPista(inicial, "entrada-1", "Acesso principal"));
            assertThat(confirmada(central, revisada)).isFalse();
            assertThat(central.sql("SELECT count(*) FROM movimento WHERE ticket_id = :id")
                    .param("id", ticketOffline).query(Long.class).single()).isZero();

            central.sql("ALTER ROLE sincronizador LOGIN").update();
            await().atMost(Duration.ofSeconds(20)).until(() -> central.sql("""
                    SELECT is_called FROM tentativas_confirmacao_configuracao
                    """).query(Boolean.class).single());
            assertThat(confirmada(central, revisada)).isFalse();
            var esperada = new ConfiguracaoPista(revisada, "entrada-1", "Acesso visitantes");
            assertThat(copia(local)).isEqualTo(esperada);
            String transacaoDaCopia = transacaoDaCopia(local);

            UUID ticketDuranteFalha = emitirTicket(http, porta, json);
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                    assertThat(local.sql("SELECT count(*) FROM outbox WHERE enviado_em IS NOT NULL")
                            .query(Long.class).single()).isEqualTo(2));
            assertThat(central.sql("SELECT count(*) FROM movimento WHERE ticket_id IN (:ids)")
                    .param("ids", List.of(ticketOffline, ticketDuranteFalha))
                    .query(Long.class).single()).isEqualTo(2);
            assertThat(confirmada(central, revisada)).isFalse();

            central.sql("DROP TRIGGER recusar_confirmacao ON configuracao_pista").update();
            aguardarConfirmacao(central, revisada);
            assertThat(transacaoDaCopia(local)).isEqualTo(transacaoDaCopia);

            central.sql("UPDATE configuracao_pista SET entregue_em = NULL WHERE versao = :versao")
                    .param("versao", inicial).update();
            aguardarConfirmacao(central, inicial);
            assertThat(copia(local)).isEqualTo(esperada);
            assertThat(transacaoDaCopia(local)).isEqualTo(transacaoDaCopia);
            assertThat(local.sql("SELECT count(*) FROM configuracao_pista").query(Long.class).single()).isEqualTo(1);
            assertThat(local.sql("SELECT count(*) FROM outbox").query(Long.class).single()).isEqualTo(2);
        }
    }

    private DriverManagerDataSource conexao(PostgreSQLContainer banco) {
        return new DriverManagerDataSource(banco.getJdbcUrl(), banco.getUsername(), banco.getPassword());
    }

    private long publicar(JdbcClient central, String nome) {
        return central.sql("""
                INSERT INTO configuracao_pista (pista, nome_exibicao)
                VALUES ('entrada-1', :nome) RETURNING versao
                """).param("nome", nome).query(Long.class).single();
    }

    private ConfiguracaoPista copia(JdbcClient local) {
        return local.sql("SELECT versao, pista, nome_exibicao FROM configuracao_pista WHERE pista = 'entrada-1'")
                .query((linha, numero) -> new ConfiguracaoPista(
                        linha.getLong("versao"), linha.getString("pista"), linha.getString("nome_exibicao")))
                .single();
    }

    private String transacaoDaCopia(JdbcClient local) {
        return local.sql("SELECT xmin::text FROM configuracao_pista WHERE pista = 'entrada-1'")
                .query(String.class).single();
    }

    private boolean confirmada(JdbcClient central, long versao) {
        return central.sql("SELECT entregue_em IS NOT NULL FROM configuracao_pista WHERE versao = :versao")
                .param("versao", versao).query(Boolean.class).single();
    }

    private void aguardarConfirmacao(JdbcClient central, long versao) {
        await().atMost(Duration.ofSeconds(20)).until(() -> confirmada(central, versao));
    }

    private void impedirConfirmacao(JdbcClient central) {
        // A sequência evidencia a tentativa mesmo com a reversão da confirmação.
        central.sql("CREATE SEQUENCE tentativas_confirmacao_configuracao").update();
        central.sql("""
                CREATE FUNCTION recusar_confirmacao_configuracao() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    PERFORM nextval('tentativas_confirmacao_configuracao');
                    RAISE EXCEPTION 'Falha simulada na confirmação central';
                END
                $$
                """).update();
        central.sql("""
                CREATE TRIGGER recusar_confirmacao BEFORE UPDATE OF entregue_em ON configuracao_pista
                FOR EACH ROW EXECUTE FUNCTION recusar_confirmacao_configuracao()
                """).update();
    }

    private UUID emitirTicket(HttpClient http, int porta, JsonMapper json) throws Exception {
        var requisicao = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + porta + "/entradas"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"pista":"entrada-1"}
                        """))
                .timeout(Duration.ofSeconds(5))
                .build();
        var entrada = http.send(requisicao, HttpResponse.BodyHandlers.ofString());
        assertThat(entrada.statusCode()).isEqualTo(201);
        return UUID.fromString(json.readTree(entrada.body()).get("id").asText());
    }
}
